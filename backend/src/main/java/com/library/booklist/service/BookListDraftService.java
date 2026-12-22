package com.library.booklist.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.booklist.dto.BookListCreateRequest;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemRequest;
import com.library.booklist.dto.BookListStageRequest;
import com.library.booklist.entity.BookListDraft;
import com.library.booklist.mapper.BookListDraftMapper;
import com.library.common.BookListDraftStatus;
import com.library.common.BookListLimits;
import com.library.common.BookListSource;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 书单对话草稿服务：草稿落库、归属校验、版本递增、幂等保存与过期清理。
 * <p>
 * 草稿内容以 AI 预览快照 JSON 存储，本模块不解析 AI 模块的 DTO，只按约定字段还原保存入参；
 * 保存复用 {@link BookListService#create} 的全部校验与限额，保证草稿与正式书单口径一致。
 */
@Slf4j
@Service
public class BookListDraftService {

    private static final String NOT_FOUND_MSG = "书单草稿不存在或无权访问";
    private static final String CONFLICT_MSG = "书单草稿状态已变化，请刷新后重试";
    private static final String CORRUPT_MSG = "书单草稿内容异常，请重新生成";
    private static final String DEFAULT_TITLE = "AI 推荐书单";
    private static final long PURGE_INTERVAL_MS = 3_600_000L;
    private static final int INITIAL_REVISION = 1;

    @Autowired
    private BookListDraftMapper draftMapper;
    @Autowired
    private BookListService bookListService;
    @Autowired
    private ObjectMapper objectMapper;

    /** 新建草稿：生成/重新生成书单预览时调用，初始版本 1、状态草稿 */
    public BookListDraft createDraft(Long userId, String payloadJson) {
        if (userId == null) {
            throw new BusinessException(400, "未登录或登录已失效");
        }
        validatePayload(payloadJson);
        BookListDraft draft = new BookListDraft();
        draft.setUserId(userId);
        draft.setStatus(BookListDraftStatus.DRAFT);
        draft.setRevision(INITIAL_REVISION);
        draft.setPayload(payloadJson);
        draftMapper.insert(draft);
        return draft;
    }

    /** 读取并校验草稿归属；不存在或非本人统一 404，避免被枚举 */
    public BookListDraft requireOwned(Long userId, Long draftId) {
        BookListDraft draft = findOwned(userId, draftId);
        if (draft == null) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        return draft;
    }

    /** 查找本人草稿；不存在、为空或非本人返回 null（用于工具自动定位可省略的 draftId） */
    public BookListDraft findOwned(Long userId, Long draftId) {
        if (userId == null || draftId == null) {
            return null;
        }
        BookListDraft draft = draftMapper.selectByIdAndUser(draftId, userId);
        if (draft == null || !userId.equals(draft.getUserId())) {
            return null;
        }
        return draft;
    }

    /** 本人最近一份仍处于草稿状态、可继续调整/保存的书单草稿；没有返回 null */
    public BookListDraft findLatestActive(Long userId) {
        if (userId == null) {
            return null;
        }
        return draftMapper.selectLatestByUserAndStatus(userId, BookListDraftStatus.DRAFT);
    }

    /**
     * 更新草稿内容并递增版本（条件更新：状态必须仍为草稿且版本未被别人改过）。
     * 未命中时区分 404 / 状态冲突 / 版本冲突，提示调用方刷新或重新生成。
     */
    public void updateDraft(Long userId, Long draftId, int expectedRevision, String payloadJson) {
        validatePayload(payloadJson);
        int rows = draftMapper.updatePayload(draftId, userId, expectedRevision, payloadJson);
        if (rows > 0) {
            return;
        }
        BookListDraft current = draftMapper.selectByIdAndUser(draftId, userId);
        if (current == null) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        if (current.getStatus() == null || current.getStatus() != BookListDraftStatus.DRAFT) {
            throw new BusinessException(400, "书单草稿已保存或已失效，无法继续调整");
        }
        throw new BusinessException(409, "书单草稿已被更新，请刷新后重试");
    }

    /** 作废旧草稿（重新生成时调用）；非本人或不存在时静默忽略 */
    public void supersede(Long userId, Long draftId) {
        if (userId == null || draftId == null) {
            return;
        }
        draftMapper.markSuperseded(draftId, userId);
    }

    /**
     * 保存草稿为正式书单：
     * 已保存的草稿幂等返回原书单；已作废的拒绝；保存成功后条件更新草稿状态。
     */
    @Transactional
    public BookListDetailVo saveDraft(Long userId, Long draftId, String titleOverride, String descriptionOverride) {
        BookListDraft draft = requireOwned(userId, draftId);
        if (draft.getStatus() != null && draft.getStatus() == BookListDraftStatus.SAVED) {
            return loadSavedDetail(userId, draft);
        }
        if (draft.getStatus() != null && draft.getStatus() == BookListDraftStatus.SUPERSEDED) {
            throw new BusinessException(400, "该书单草稿已失效，请重新生成后再保存");
        }
        BookListCreateRequest req = toCreateRequest(draft, titleOverride, descriptionOverride);
        BookListDetailVo detail = bookListService.create(userId, req);
        if (draftMapper.markSaved(draft.getId(), userId, detail.getId()) == 0) {
            // 并发保存/调整：事务回滚，避免产生无人引用的重复书单
            throw new BusinessException(409, CONFLICT_MSG);
        }
        return detail;
    }

    /** 定时清理过期且未保存的草稿，避免对话预览长期堆积占表 */
    @Scheduled(fixedDelay = PURGE_INTERVAL_MS)
    public void purgeStaleDrafts() {
        try {
            LocalDateTime cutoff = LocalDateTime.now().minusDays(BookListLimits.DRAFT_RETENTION_DAYS);
            int removed = draftMapper.deleteStale(cutoff);
            if (removed > 0) {
                log.info("[BookListDraft] 清理过期草稿 {} 条", removed);
            }
        } catch (Exception e) {
            // 清理失败不影响业务，下次调度重试
            log.warn("[BookListDraft] 清理过期草稿失败：{}", e.getMessage());
        }
    }

    private void validatePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            throw new BusinessException(400, "书单草稿内容为空");
        }
        if (payloadJson.length() > BookListLimits.DRAFT_PAYLOAD_MAX_LEN) {
            throw new BusinessException(400, "书单草稿内容过长");
        }
    }

    private BookListDetailVo loadSavedDetail(Long userId, BookListDraft draft) {
        if (draft.getSavedListId() == null) {
            throw new BusinessException(400, "该书单草稿保存的书单已被删除，请重新生成草稿");
        }
        return bookListService.detail(userId, draft.getSavedListId());
    }

    private BookListCreateRequest toCreateRequest(BookListDraft draft, String titleOverride, String descriptionOverride) {
        JsonNode root = parseRoot(draft.getPayload());
        String guide = textOrNull(root.get("guide"));
        if (guide != null && guide.length() > BookListLimits.GUIDE_MAX_LEN) {
            throw new BusinessException(400, "书单导读超出长度限制，请重新生成");
        }
        List<BookListStageRequest> stages = parseStages(root.get("stages"));
        if (stages.isEmpty() || countItems(stages) == 0) {
            throw new BusinessException(400, "书单草稿中没有可保存的书目，请重新生成");
        }
        BookListCreateRequest req = new BookListCreateRequest();
        req.setTitle(resolveTitle(root, titleOverride));
        req.setDescription(resolveDescription(root, descriptionOverride));
        req.setGuide(guide);
        req.setSource(BookListSource.AI);
        req.setGenerationMeta(parseMeta(root.get("meta")));
        req.setStages(stages);
        return req;
    }

    private JsonNode parseRoot(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            if (root == null || !root.isObject()) {
                throw new BusinessException(400, CORRUPT_MSG);
            }
            return root;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, CORRUPT_MSG);
        }
    }

    private String resolveTitle(JsonNode root, String override) {
        String raw = override != null ? override : text(root.get("title"));
        String title = raw == null ? "" : raw.strip();
        if (title.isEmpty()) {
            if (override != null) {
                throw new BusinessException(400, "书单标题不能为空");
            }
            title = DEFAULT_TITLE;
        }
        if (title.length() > BookListLimits.TITLE_MAX_LEN) {
            throw new BusinessException(400, "书单标题不能超过 " + BookListLimits.TITLE_MAX_LEN + " 字");
        }
        if (title.matches(".*\\p{Cntrl}.*")) {
            throw new BusinessException(400, "书单标题不能包含换行或控制字符");
        }
        return title;
    }

    private String resolveDescription(JsonNode root, String override) {
        String raw = override != null ? override : text(root.get("description"));
        String desc = raw == null ? "" : raw.strip();
        if (desc.length() > BookListLimits.DESCRIPTION_MAX_LEN) {
            throw new BusinessException(400, "书单简介不能超过 " + BookListLimits.DESCRIPTION_MAX_LEN + " 字");
        }
        return desc;
    }

    private List<BookListStageRequest> parseStages(JsonNode node) {
        List<BookListStageRequest> stages = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return stages;
        }
        for (JsonNode stageNode : node) {
            if (stageNode == null || !stageNode.isObject()) {
                continue;
            }
            BookListStageRequest stage = new BookListStageRequest();
            stage.setName(limitText(text(stageNode.get("name")), BookListLimits.STAGE_NAME_MAX_LEN));
            stage.setGoal(limitText(text(stageNode.get("goal")), BookListLimits.STAGE_GOAL_MAX_LEN));
            JsonNode itemsNode = stageNode.get("items");
            if (itemsNode != null && itemsNode.isArray()) {
                for (JsonNode itemNode : itemsNode) {
                    BookListItemRequest item = parseItem(itemNode);
                    if (item != null) {
                        stage.getItems().add(item);
                    }
                }
            }
            if (!stage.getItems().isEmpty()) {
                stages.add(stage);
            }
        }
        return stages;
    }

    private BookListItemRequest parseItem(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        Long bookId = parseBookId(node.get("bookId"));
        if (bookId == null) {
            return null;
        }
        BookListItemRequest item = new BookListItemRequest();
        item.setBookId(bookId);
        item.setReason(limitText(text(node.get("reason")), BookListLimits.REASON_MAX_LEN));
        return item;
    }

    private Long parseBookId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.asLong();
            }
            if (!node.isTextual()) {
                return null;
            }
            String text = node.asText("").trim();
            return text.isEmpty() ? null : Long.parseLong(text);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> parseMeta(JsonNode node) {
        if (node == null || !node.isObject()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> meta = objectMapper.convertValue(node,
                    new TypeReference<Map<String, Object>>() {
                    });
            return meta == null ? new LinkedHashMap<>() : meta;
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private int countItems(List<BookListStageRequest> stages) {
        int total = 0;
        for (BookListStageRequest stage : stages) {
            total += stage.getItems() == null ? 0 : stage.getItems().size();
        }
        return total;
    }

    private String text(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private String textOrNull(JsonNode node) {
        String text = text(node);
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String limitText(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String trimmed = value.strip();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }
}
