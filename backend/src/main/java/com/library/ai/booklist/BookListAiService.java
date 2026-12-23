package com.library.ai.booklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.dto.BookListDraftItemVo;
import com.library.ai.dto.BookListDraftStageVo;
import com.library.ai.dto.BookListDraftVo;
import com.library.ai.dto.BookListGenerateRequest;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.booklist.entity.BookListDraft;
import com.library.booklist.service.BookListDraftService;
import com.library.borrow.entity.Borrow;
import com.library.borrow.service.BorrowService;
import com.library.common.BookListDraftStatus;
import com.library.common.BookListLimits;
import com.library.common.BookListSource;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * AI 书单生成与对话调整编排：借阅历史 → 馆藏候选召回 → 模型生成/修改导读与阅读线 → 服务端校验 → 兜底。
 * <p>
 * 生成与调整结果以草稿形式落库（booklist_drafts），前端按 draftId/revision 展示与去重；
 * 保存由书单模块把草稿转为正式书单。馆藏存在性由候选池 + 校验器 + 保存接口三层保证，
 * 模型无法把馆藏外的书塞进书单。
 */
@Slf4j
@Service
public class BookListAiService {

    private static final String STRATEGY_CF = "CF_VECTOR";
    private static final String STRATEGY_THEME = "THEME";
    private static final String STRATEGY_PROFILE = "PROFILE";
    /** 清洗被模型写入读者原话后的中性推荐理由 */
    private static final String NEUTRAL_REASON = "馆藏精选，适合本阶段阅读";
    /** 候选召回的检索标签式理由（不是面向读者的图书推荐理由） */
    private static final Pattern RETRIEVAL_TAG_REASON = Pattern.compile("^与「.*」主题相关$");
    /** 完整读者原话达到该长度才做包含匹配，避免「物理」这类短词误伤正常简介 */
    private static final int MIN_FULL_INSTRUCTION_LEAK_LEN = 4;

    @Autowired
    private BookListCandidateService candidateService;
    @Autowired
    private BorrowService borrowService;
    @Autowired
    private AiModelFactory aiModelFactory;
    @Autowired
    private BookListDraftService bookListDraftService;
    @Autowired
    private ObjectMapper objectMapper;

    private final BookListDraftValidator validator = new BookListDraftValidator();

    /**
     * 生成书单预览。
     *
     * @throws BusinessException(400) 主题或数量参数不合法 / 馆藏中没有可推荐图书
     */
    public BookListDraftVo generateDraft(Long userId, BookListGenerateRequest req) {
        String theme = BookListInputValidator.validateTheme(req == null ? null : req.getTheme());
        int count = BookListInputValidator.validateCount(req == null ? null : req.getCount());
        boolean includeRead = req != null && Boolean.TRUE.equals(req.getIncludeRead());

        List<Borrow> borrows = borrowService.listByUser(userId);
        List<Long> historyBookIds = realHistoryBookIds(borrows);
        Set<Long> readBookIds = new LinkedHashSet<>(historyBookIds);

        List<BookListCandidate> candidates = candidateService.recall(
                userId, theme, includeRead, readBookIds, historyBookIds, count);
        if (candidates.isEmpty()) {
            throw new BusinessException(400, emptyMessage(theme, includeRead));
        }
        int targetCount = Math.min(count, candidates.size());
        Map<Long, BookListCandidate> candidateMap = new LinkedHashMap<>();
        for (BookListCandidate c : candidates) {
            candidateMap.put(c.bookId(), c);
        }

        boolean cfEligible = candidateService.isCfEligible(readBookIds.size());
        Strategy strategy = resolveStrategy(theme, cfEligible);
        String defaultTitle = BookListFallbackBuilder.title(theme);
        String defaultDescription = BookListFallbackBuilder.description(theme, targetCount);

        List<String> historySummary = candidateService.historySummary(historyBookIds);
        String prompt = BookListAiPromptBuilder.build(theme, historySummary, candidates, targetCount);
        BookListDraftValidator.ValidationResult result = callModel(
                prompt, candidateMap, candidates, targetCount, defaultTitle, defaultDescription);

        BookListDraftVo vo = new BookListDraftVo();
        vo.setSource(BookListSource.AI);
        int total;
        int filteredCount;
        boolean aiGenerated;
        if (result != null) {
            List<BookListDraftStageVo> stages = result.stages();
            total = countItems(stages);
            filteredCount = result.filteredCount();
            aiGenerated = true;
            vo.setTitle(result.title() == null || result.title().isBlank() ? defaultTitle : result.title());
            vo.setDescription(result.description() == null || result.description().isBlank()
                    ? defaultDescription : result.description());
            vo.setGuide(result.guide() == null || result.guide().isBlank()
                    ? BookListFallbackBuilder.guide(theme, total, stages.size()) : result.guide());
            vo.setStages(stages);
        } else {
            List<BookListDraftStageVo> stages = BookListFallbackBuilder.buildStages(candidates, targetCount);
            total = countItems(stages);
            filteredCount = 0;
            aiGenerated = false;
            vo.setTitle(defaultTitle);
            vo.setDescription(defaultDescription);
            vo.setGuide(BookListFallbackBuilder.guide(theme, total, stages.size()));
            vo.setStages(stages);
        }
        vo.setTotal(total);
        vo.setMeta(buildMeta(strategy, readBookIds.size(), candidates.size(), count, total,
                filteredCount, aiGenerated, theme, includeRead));
        // 草稿落库：对话内调整与保存都以服务端 draftId 为准，不信任客户端回传的整份书单 JSON
        BookListDraft draft = bookListDraftService.createDraft(userId, serializeDraft(vo));
        vo.setDraftId(draft.getId());
        vo.setRevision(draft.getRevision());
        Long replaceDraftId = req == null ? null : req.getReplaceDraftId();
        if (replaceDraftId != null && !replaceDraftId.equals(draft.getId())) {
            bookListDraftService.supersede(userId, replaceDraftId);
        }
        return vo;
    }

    /**
     * 按读者自然语言要求调整已有书单草稿，成功后递增草稿版本。
     * <p>
     * 候选池由「当前草稿书目（刷新馆藏状态）」+「按调整要求召回的新候选」+「原主题候选」组成；
     * 模型输出仍走同一套校验器（候选池、数量、长度、阶段上限），失败时走确定性兜底保证可用。
     *
     * @throws BusinessException 400 参数/状态/馆藏不满足；404 草稿不存在或非本人；409 草稿被并发更新
     */
    public BookListDraftVo adjustDraft(Long userId, Long draftId, String rawInstruction) {
        if (draftId == null) {
            throw new BusinessException(400, "缺少书单草稿 ID，请先生成书单");
        }
        String instruction = BookListInputValidator.validateInstruction(rawInstruction);
        BookListDraft draft = bookListDraftService.requireOwned(userId, draftId);
        requireAdjustable(draft);
        BookListDraftVo current = parseDraft(draft);
        int currentTotal = countItems(current.getStages());
        if (currentTotal <= 0) {
            throw new BusinessException(400, "当前书单草稿没有书目，请重新生成后再调整");
        }
        int revision = draft.getRevision() == null ? 1 : draft.getRevision();
        int targetCount = resolveAdjustTargetCount(instruction, currentTotal);
        Map<String, Object> meta = current.getMeta() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(current.getMeta());
        String originalTheme = stringValue(meta.get("theme"));
        Boolean readHint = BookListInputValidator.includeReadIntent(instruction);
        boolean includeRead = readHint != null ? readHint : Boolean.TRUE.equals(meta.get("includeRead"));

        List<Borrow> borrows = borrowService.listByUser(userId);
        List<Long> historyBookIds = realHistoryBookIds(borrows);
        Set<Long> readBookIds = new LinkedHashSet<>(historyBookIds);
        List<Long> existingIds = collectBookIds(current.getStages());
        List<BookListCandidate> candidates = candidateService.recallForAdjust(userId,
                existingIds, collectReasons(current.getStages()), instruction,
                originalTheme, includeRead, readBookIds, historyBookIds, targetCount);
        if (candidates.isEmpty()) {
            throw new BusinessException(400, "馆藏中暂无符合调整要求的可推荐图书，请换个说法或重新生成");
        }
        Map<Long, BookListCandidate> candidateMap = new LinkedHashMap<>();
        for (BookListCandidate c : candidates) {
            candidateMap.put(c.bookId(), c);
        }
        List<BookListCandidate> fillOrder = orderCandidatesForFill(candidates, existingIds);
        String prompt = BookListAiPromptBuilder.buildAdjust(current, instruction, candidates, targetCount);
        BookListDraftValidator.ValidationResult result = callModel(prompt, candidateMap, fillOrder,
                targetCount, defaultTitle(current), defaultDescription(current));

        List<BookListDraftStageVo> stages;
        int filteredCount;
        boolean aiGenerated;
        String title = current.getTitle();
        String description = current.getDescription();
        String guide = current.getGuide();
        if (result != null) {
            stages = result.stages();
            filteredCount = result.filteredCount();
            aiGenerated = true;
            title = useIfNotBlank(result.title(), title);
            description = useIfNotBlank(result.description(), description);
            guide = useIfNotBlank(result.guide(), guide);
        } else {
            stages = BookListFallbackBuilder.adjustStages(current.getStages(), fillOrder, targetCount);
            filteredCount = 0;
            aiGenerated = false;
        }
        // 防御性清洗：模型偶尔把读者原话或检索标签写进简介/导读/阶段/推荐理由，命中时回退原内容或中性文案
        title = stripInstructionLeak(title, current.getTitle(), instruction);
        description = stripInstructionLeak(description, current.getDescription(), instruction);
        guide = stripInstructionLeak(guide, current.getGuide(), instruction);
        sanitizeStageLeaks(stages, current.getStages(), instruction);
        int total = countItems(stages);
        BookListDraftVo next = new BookListDraftVo();
        next.setDraftId(draft.getId());
        next.setRevision(revision + 1);
        next.setTitle(title == null || title.isBlank() ? BookListFallbackBuilder.title(null) : title);
        next.setDescription(description == null ? "" : description);
        next.setGuide(guide == null ? "" : guide);
        next.setSource(BookListSource.AI);
        next.setStages(stages);
        next.setTotal(total);
        next.setMeta(updateAdjustMeta(meta, instruction, targetCount, total, filteredCount,
                aiGenerated, candidates.size()));
        bookListDraftService.updateDraft(userId, draftId, revision, serializeDraft(next));
        return next;
    }

    private void requireAdjustable(BookListDraft draft) {
        int status = draft.getStatus() == null ? BookListDraftStatus.DRAFT : draft.getStatus();
        if (status == BookListDraftStatus.SAVED) {
            throw new BusinessException(400, "该书单草稿已保存为正式书单，不能再按草稿调整；"
                    + "如需修改已保存书单，请先调用 listMyBookLists / getMyBookListDetail 查看，"
                    + "再使用 updateBookListInfo 等已保存书单工具");
        }
        if (status == BookListDraftStatus.SUPERSEDED) {
            throw new BusinessException(400, "该书单草稿已失效，请重新生成后再调整");
        }
    }

    private BookListDraftVo parseDraft(BookListDraft draft) {
        try {
            BookListDraftVo vo = objectMapper.readValue(draft.getPayload(), BookListDraftVo.class);
            if (vo == null) {
                throw new BusinessException(400, "书单草稿内容异常，请重新生成");
            }
            if (vo.getStages() == null) {
                vo.setStages(new ArrayList<>());
            }
            vo.setDraftId(draft.getId());
            vo.setRevision(draft.getRevision());
            return vo;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "书单草稿内容异常，请重新生成");
        }
    }

    private String serializeDraft(BookListDraftVo vo) {
        try {
            return objectMapper.writeValueAsString(vo);
        } catch (Exception e) {
            log.warn("[BookListAI] 草稿序列化失败：{}", e.getMessage());
            throw new BusinessException(500, "书单草稿保存失败，请稍后重试");
        }
    }

    private int resolveAdjustTargetCount(String instruction, int currentTotal) {
        Integer requested = BookListInputValidator.extractTargetCount(instruction, currentTotal);
        if (requested == null) {
            return currentTotal;
        }
        if (requested < BookListLimits.AI_MIN_COUNT || requested > BookListLimits.AI_MAX_COUNT) {
            throw new BusinessException(400, "书单数量需在 " + BookListLimits.AI_MIN_COUNT
                    + "-" + BookListLimits.AI_MAX_COUNT + " 本之间");
        }
        return requested;
    }

    /** 草稿已有书目按阅读顺序提取 bookId（过滤空值） */
    private List<Long> collectBookIds(List<BookListDraftStageVo> stages) {
        List<Long> ids = new ArrayList<>();
        if (stages == null) {
            return ids;
        }
        for (BookListDraftStageVo stage : stages) {
            if (stage == null || stage.getItems() == null) {
                continue;
            }
            for (BookListDraftItemVo item : stage.getItems()) {
                if (item != null && item.getBookId() != null && !ids.contains(item.getBookId())) {
                    ids.add(item.getBookId());
                }
            }
        }
        return ids;
    }

    private Map<Long, String> collectReasons(List<BookListDraftStageVo> stages) {
        Map<Long, String> reasons = new LinkedHashMap<>();
        if (stages == null) {
            return reasons;
        }
        for (BookListDraftStageVo stage : stages) {
            if (stage == null || stage.getItems() == null) {
                continue;
            }
            for (BookListDraftItemVo item : stage.getItems()) {
                if (item != null && item.getBookId() != null && !reasons.containsKey(item.getBookId())) {
                    reasons.put(item.getBookId(), item.getReason());
                }
            }
        }
        return reasons;
    }

    /** 校验器补齐数量时优先用新召回候选，避免模型刚要求换掉的书又被原样补回 */
    private List<BookListCandidate> orderCandidatesForFill(List<BookListCandidate> candidates,
                                                           List<Long> existingBookIds) {
        Set<Long> existing = new LinkedHashSet<>(existingBookIds);
        List<BookListCandidate> ordered = new ArrayList<>();
        for (BookListCandidate c : candidates) {
            if (!existing.contains(c.bookId())) {
                ordered.add(c);
            }
        }
        for (BookListCandidate c : candidates) {
            if (existing.contains(c.bookId())) {
                ordered.add(c);
            }
        }
        return ordered;
    }

    private Map<String, Object> updateAdjustMeta(Map<String, Object> base, String instruction,
                                                 int targetCount, int total, int filteredCount,
                                                 boolean aiGenerated, int candidateCount) {
        Map<String, Object> meta = new LinkedHashMap<>(base);
        meta.put("requestedCount", targetCount);
        meta.put("actualCount", total);
        meta.put("filteredCount", filteredCount);
        meta.put("candidateCount", candidateCount);
        meta.put("fallbackUsed", !aiGenerated);
        meta.put("aiGenerated", aiGenerated);
        meta.put("insufficient", total < targetCount);
        int adjustCount = 0;
        Object previous = meta.get("adjustCount");
        if (previous instanceof Number n) {
            adjustCount = n.intValue();
        }
        meta.put("adjustCount", adjustCount + 1);
        meta.put("lastInstruction", truncate(instruction, BookListLimits.AI_INSTRUCTION_META_MAX_LEN));
        meta.put("adjustedAt", LocalDateTime.now().toString());
        return meta;
    }

    private String defaultTitle(BookListDraftVo current) {
        return current.getTitle() == null || current.getTitle().isBlank()
                ? BookListFallbackBuilder.title(null) : current.getTitle();
    }

    private String defaultDescription(BookListDraftVo current) {
        return current.getDescription() == null ? "" : current.getDescription();
    }

    private String useIfNotBlank(String candidate, String fallback) {
        return candidate == null || candidate.isBlank() ? fallback : candidate;
    }

    private String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? null : text;
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return null;
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private String stripInstructionLeak(String candidate, String fallback, String instruction) {
        if (candidate == null) {
            return fallback;
        }
        if (leaksInstruction(candidate, instruction)) {
            return fallback == null ? "" : fallback;
        }
        return candidate;
    }

    private boolean leaksInstruction(String text, String instruction) {
        if (text == null || instruction == null) {
            return false;
        }
        String cleanInstruction = instruction.strip();
        if (cleanInstruction.isEmpty()) {
            return false;
        }
        if (RETRIEVAL_TAG_REASON.matcher(text.strip()).matches()) {
            return true;
        }
        return cleanInstruction.length() >= MIN_FULL_INSTRUCTION_LEAK_LEN && text.contains(cleanInstruction);
    }

    private void sanitizeStageLeaks(List<BookListDraftStageVo> stages, List<BookListDraftStageVo> currentStages,
                                    String instruction) {
        if (stages == null) {
            return;
        }
        for (int i = 0; i < stages.size(); i++) {
            BookListDraftStageVo stage = stages.get(i);
            if (stage == null) {
                continue;
            }
            BookListDraftStageVo currentStage = currentStages != null && i < currentStages.size()
                    ? currentStages.get(i) : null;
            if (leaksInstruction(stage.getName(), instruction)) {
                stage.setName(currentStage != null && currentStage.getName() != null ? currentStage.getName() : "");
            }
            if (leaksInstruction(stage.getGoal(), instruction)) {
                stage.setGoal(currentStage != null && currentStage.getGoal() != null ? currentStage.getGoal() : "");
            }
            if (stage.getItems() == null) {
                continue;
            }
            for (BookListDraftItemVo item : stage.getItems()) {
                if (item != null && leaksInstruction(item.getReason(), instruction)) {
                    item.setReason(NEUTRAL_REASON);
                }
            }
        }
    }

    /** 逐渠道尝试模型；全部失败返回 null，由调用方走确定性兜底 */
    private BookListDraftValidator.ValidationResult callModel(
            String prompt, Map<Long, BookListCandidate> candidateMap, List<BookListCandidate> candidates,
            int targetCount, String defaultTitle, String defaultDescription) {
        List<AiConfig> configs;
        try {
            configs = aiModelFactory.orderedCandidates();
        } catch (Exception e) {
            log.warn("[BookListAI] 读取 AI 渠道失败，走本地兜底：{}", aiModelFactory.truncateAttempt(e));
            return null;
        }
        int attempts = 0;
        for (AiConfig cfg : configs) {
            if (attempts >= BookListLimits.AI_MAX_ATTEMPTS) {
                break;
            }
            if (cfg.apiKey() == null || cfg.apiKey().isBlank()) {
                continue;
            }
            attempts++;
            try {
                String raw = aiModelFactory.getOrBuildBookListModel(cfg).chat(prompt);
                BookListDraftValidator.ValidationResult result = validator.validate(
                        raw, candidateMap, candidates, targetCount, defaultTitle, defaultDescription);
                if (result != null) {
                    log.info("[BookListAI] 生成成功：候选 {} 本，输出 {} 个阶段，渠道={}",
                            candidates.size(), result.stages().size(), aiModelFactory.channelLabel(cfg));
                    return result;
                }
                log.info("[BookListAI] 模型输出无可用书目，尝试下一渠道，渠道={}", aiModelFactory.channelLabel(cfg));
            } catch (Exception e) {
                log.warn("[BookListAI] 渠道生成失败，渠道={}：{}",
                        aiModelFactory.channelLabel(cfg), aiModelFactory.truncateAttempt(e));
            }
        }
        log.info("[BookListAI] 无可用 AI 输出（候选 {} 本），走本地兜底书单", candidates.size());
        return null;
    }

    /** 真实借阅历史：borrowTime 非空（排除待取书与已取消），按借阅时间倒序去重 */
    private List<Long> realHistoryBookIds(List<Borrow> borrows) {
        if (borrows == null || borrows.isEmpty()) {
            return List.of();
        }
        return borrows.stream()
                .filter(b -> b != null && b.getBookId() != null && b.getBorrowTime() != null)
                .sorted(Comparator.comparing(Borrow::getBorrowTime).reversed())
                .map(Borrow::getBookId)
                .distinct()
                .toList();
    }

    private int countItems(List<BookListDraftStageVo> stages) {
        int total = 0;
        for (BookListDraftStageVo stage : stages) {
            total += stage.getItems().size();
        }
        return total;
    }

    private Map<String, Object> buildMeta(Strategy strategy, int historyCount, int candidateCount,
                                          int requestedCount, int actualCount, int filteredCount,
                                          boolean aiGenerated, String theme, boolean includeRead) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("strategy", strategy.code());
        meta.put("strategyLabel", strategy.label());
        meta.put("historyCount", historyCount);
        meta.put("candidateCount", candidateCount);
        meta.put("requestedCount", requestedCount);
        meta.put("actualCount", actualCount);
        meta.put("filteredCount", filteredCount);
        meta.put("fallbackUsed", !aiGenerated);
        meta.put("aiGenerated", aiGenerated);
        meta.put("insufficient", actualCount < requestedCount);
        // 保留生成参数：AI 助手卡片「重新生成」时按原条件重试，无需用户重新描述
        meta.put("theme", theme == null ? "" : theme);
        meta.put("includeRead", includeRead);
        meta.put("generatedAt", LocalDateTime.now().toString());
        return meta;
    }

    private Strategy resolveStrategy(String theme, boolean cfEligible) {
        if (theme != null) {
            return new Strategy(STRATEGY_THEME, cfEligible ? "主题语义 + 借阅协同过滤" : "主题语义召回");
        }
        if (cfEligible) {
            return new Strategy(STRATEGY_CF, "借阅协同过滤 + 语义召回");
        }
        return new Strategy(STRATEGY_PROFILE, "专业画像与热门兜底");
    }

    private String emptyMessage(String theme, boolean includeRead) {
        if (theme != null) {
            return "馆藏中暂无与「" + theme + "」匹配的可推荐新书，可尝试更换主题或允许包含已读图书";
        }
        if (!includeRead) {
            return "馆藏中暂无可推荐的新书，可尝试允许包含已读图书";
        }
        return "馆藏中暂无可以加入书单的图书";
    }

    private record Strategy(String code, String label) {
    }
}
