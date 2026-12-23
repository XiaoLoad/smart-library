package com.library.booklist.service;

import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListOrderRequest;
import com.library.booklist.dto.BookListStageOrderRequest;
import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import com.library.booklist.mapper.BookListMapper;
import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 已保存书单的编辑服务：部分更新基本信息、阶段名称/目标、单条书目的推荐理由与阶段/位置调整。
 * <p>
 * 从 {@link BookListService} 拆出：原有书单服务已接近 FileLength 上限，编辑类写操作独立成类。
 * 所有方法只接收登录态 userId，归属校验不通过统一 404（不泄露他人书单是否存在）；
 * 这些方法会被 AI 工具直接调用（不经过 Controller 的 @Valid），长度、控制字符与位置边界必须在服务层兜底。
 */
@Service
public class BookListManageService {

    private static final String NOT_FOUND_MSG = "书单不存在或无权访问";
    private static final String CONFLICT_MSG = "书单内容已变化，请刷新后重试";

    @Autowired
    private BookListMapper bookListMapper;
    @Autowired
    private BookListProgressService progressService;
    @Autowired
    private BookListService bookListService;

    /**
     * 部分更新书单基本信息：null 表示保持原值，非 null 才校验并覆盖。
     * description/guide 传空字符串表示清空。
     */
    @Transactional
    public BookListDetailVo updatePartial(Long userId, Long listId, String title, String description, String guide) {
        BookList current = requireOwned(listId, userId);
        if (title == null && description == null && guide == null) {
            throw new BusinessException(400, "请提供要修改的书单内容");
        }
        String nextTitle = title == null ? current.getTitle() : validateTitle(title);
        String nextDescription = description == null ? trimToEmpty(current.getDescription())
                : validateDescription(description);
        String nextGuide = guide == null ? current.getGuide() : validateGuide(guide);
        BookList list = new BookList();
        list.setId(listId);
        list.setTitle(nextTitle);
        list.setDescription(nextDescription);
        list.setGuide(nextGuide);
        if (bookListMapper.updateInfo(list) == 0) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        return progressService.buildDetail(bookListMapper.selectById(listId));
    }

    /** 修改阶段名称/目标（null 表示保持原值） */
    @Transactional
    public BookListDetailVo updateStage(Long userId, Long listId, Long stageId, String name, String goal) {
        requireOwned(listId, userId);
        if (stageId == null) {
            throw new BusinessException(400, "缺少阶段 ID");
        }
        if (name == null && goal == null) {
            throw new BusinessException(400, "请提供要修改的阶段内容");
        }
        BookListStage target = null;
        for (BookListStage stage : bookListMapper.selectStagesByListId(listId)) {
            if (stageId.equals(stage.getId())) {
                target = stage;
                break;
            }
        }
        if (target == null) {
            throw new BusinessException(404, "阶段不存在或不属于该书单");
        }
        if (name != null) {
            String trimmed = name.trim();
            if (trimmed.length() > BookListLimits.STAGE_NAME_MAX_LEN) {
                throw new BusinessException(400, "阶段名称不能超过 " + BookListLimits.STAGE_NAME_MAX_LEN + " 字");
            }
            if (trimmed.matches(".*\\p{Cntrl}.*")) {
                throw new BusinessException(400, "阶段名称不能包含换行或控制字符");
            }
            target.setName(trimmed);
        }
        if (goal != null) {
            String trimmed = goal.trim();
            if (trimmed.length() > BookListLimits.STAGE_GOAL_MAX_LEN) {
                throw new BusinessException(400, "阶段目标不能超过 " + BookListLimits.STAGE_GOAL_MAX_LEN + " 字");
            }
            target.setGoal(trimmed);
        }
        if (bookListMapper.updateStage(target) == 0) {
            throw new BusinessException(404, "阶段不存在或不属于该书单");
        }
        bookListMapper.touchUpdateTime(listId);
        return progressService.buildDetail(bookListMapper.selectById(listId));
    }

    /**
     * 编辑单条书目：修改推荐理由和/或调整所属阶段与阶段内位置（null 表示不变）。
     * <p>
     * 移动在事务内基于当前完整顺序重新排位并复用 {@link BookListService#reorder} 的覆盖校验，
     * 不接收客户端回传的整份排序数组，避免模型拼错条目导致误删/漏排。
     */
    @Transactional
    public BookListDetailVo updateItem(Long userId, Long listId, Long itemId,
                                       String reason, Long targetStageId, Integer position) {
        requireOwned(listId, userId);
        if (itemId == null) {
            throw new BusinessException(400, "缺少书目条目 ID");
        }
        boolean changeReason = reason != null;
        boolean move = targetStageId != null || position != null;
        if (!changeReason && !move) {
            throw new BusinessException(400, "请提供要修改的书目内容");
        }
        List<BookListStage> stages = bookListMapper.selectStagesByListId(listId);
        List<BookListItem> items = bookListMapper.selectItemsByListId(listId);
        BookListItem targetItem = null;
        for (BookListItem item : items) {
            if (itemId.equals(item.getId())) {
                targetItem = item;
                break;
            }
        }
        if (targetItem == null) {
            throw new BusinessException(404, "书单条目不存在或不属于该书单");
        }
        if (changeReason) {
            String trimmed = reason.trim();
            if (trimmed.length() > BookListLimits.REASON_MAX_LEN) {
                throw new BusinessException(400, "推荐理由不能超过 " + BookListLimits.REASON_MAX_LEN + " 字");
            }
            if (bookListMapper.updateItemReason(itemId, listId, trimmed) == 0) {
                throw new BusinessException(404, "书单条目不存在或不属于该书单");
            }
        }
        if (move) {
            applyMove(userId, listId, targetItem, stages, items, targetStageId, position);
        } else {
            bookListMapper.touchUpdateTime(listId);
        }
        return progressService.buildDetail(bookListMapper.selectById(listId));
    }

    /** 在内存中把条目移动到目标阶段/位置，组装完整顺序后复用 reorder 落库 */
    private void applyMove(Long userId, Long listId, BookListItem targetItem, List<BookListStage> stages,
                           List<BookListItem> items, Long targetStageId, Integer position) {
        if (stages.isEmpty()) {
            throw new BusinessException(409, CONFLICT_MSG);
        }
        Long destStageId = targetStageId == null ? targetItem.getStageId() : targetStageId;
        boolean destExists = stages.stream().anyMatch(s -> s.getId().equals(destStageId));
        if (!destExists) {
            throw new BusinessException(400, "目标阶段不存在或不属于该书单");
        }
        Map<Long, List<BookListItem>> byStage = new LinkedHashMap<>();
        for (BookListStage stage : stages) {
            byStage.put(stage.getId(), new ArrayList<>());
        }
        List<BookListItem> sorted = new ArrayList<>(items);
        sorted.sort((a, b) -> {
            int sa = a.getSortOrder() == null ? 0 : a.getSortOrder();
            int sb = b.getSortOrder() == null ? 0 : b.getSortOrder();
            if (sa != sb) {
                return Integer.compare(sa, sb);
            }
            long ia = a.getId() == null ? 0L : a.getId();
            long ib = b.getId() == null ? 0L : b.getId();
            return Long.compare(ia, ib);
        });
        for (BookListItem item : sorted) {
            if (!targetItem.getId().equals(item.getId())) {
                List<BookListItem> bucket = byStage.get(item.getStageId());
                if (bucket != null) {
                    bucket.add(item);
                }
            }
        }
        List<BookListItem> dest = byStage.get(destStageId);
        int pos = position == null ? dest.size() + 1 : position;
        if (pos < 1 || pos > dest.size() + 1) {
            throw new BusinessException(400, "目标位置超出范围（1-" + (dest.size() + 1) + "）");
        }
        dest.add(pos - 1, targetItem);
        BookListOrderRequest req = new BookListOrderRequest();
        List<BookListStageOrderRequest> reqStages = new ArrayList<>();
        for (BookListStage stage : stages) {
            BookListStageOrderRequest reqStage = new BookListStageOrderRequest();
            reqStage.setStageId(stage.getId());
            reqStage.setName(stage.getName() == null ? "" : stage.getName());
            reqStage.setGoal(stage.getGoal() == null ? "" : stage.getGoal());
            List<Long> itemIds = new ArrayList<>();
            for (BookListItem item : byStage.get(stage.getId())) {
                itemIds.add(item.getId());
            }
            reqStage.setItemIds(itemIds);
            reqStages.add(reqStage);
        }
        req.setStages(reqStages);
        bookListService.reorder(userId, listId, req);
    }

    /** 校验书单归属；不存在或非本人一律 404，避免被枚举 */
    private BookList requireOwned(Long listId, Long userId) {
        BookList list = listId == null ? null : bookListMapper.selectById(listId);
        if (list == null || userId == null || !userId.equals(list.getUserId())) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        return list;
    }

    private String validateTitle(String raw) {
        String title = raw == null ? "" : raw.trim();
        if (title.isEmpty()) {
            throw new BusinessException(400, "书单标题不能为空");
        }
        if (title.length() > BookListLimits.TITLE_MAX_LEN) {
            throw new BusinessException(400, "书单标题不能超过 " + BookListLimits.TITLE_MAX_LEN + " 字");
        }
        if (title.matches(".*\\p{Cntrl}.*")) {
            throw new BusinessException(400, "书单标题不能包含换行或控制字符");
        }
        return title;
    }

    private String validateDescription(String raw) {
        String description = raw == null ? "" : raw.trim();
        if (description.length() > BookListLimits.DESCRIPTION_MAX_LEN) {
            throw new BusinessException(400, "书单简介不能超过 " + BookListLimits.DESCRIPTION_MAX_LEN + " 字");
        }
        return description;
    }

    private String validateGuide(String raw) {
        String guide = trimToNull(raw);
        if (guide != null && guide.length() > BookListLimits.GUIDE_MAX_LEN) {
            throw new BusinessException(400, "导读不能超过 " + BookListLimits.GUIDE_MAX_LEN + " 字");
        }
        return guide;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
