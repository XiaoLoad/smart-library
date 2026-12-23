package com.library.ai.tools;

import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemVo;
import com.library.booklist.dto.BookListStageVo;
import com.library.booklist.dto.BookListSummaryVo;
import com.library.book.entity.Book;
import com.library.booklist.service.BookListReadingState;
import com.library.common.BookListLimits;
import com.library.common.EnabledStatus;
import com.library.common.exception.BusinessException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 已保存书单工具共用辅助：书单/条目定位、歧义候选返回、详情结果投影与阅读状态文案。
 * <p>
 * 所有定位只在当前会话 userId 的书单范围内进行（Service 层做归属校验），
 * 模型传入的 listId/itemId 不可信，命中失败按 404/400 返回；书名匹配到多份/多本时
 * 返回候选让用户选定，不替用户挑（与 applyBorrow 同名多书返回候选同一策略）。
 */
final class BookListToolSupport {

    /** 工具结果与卡片里的导读预览上限：完整导读仍可到「我的书单」查看，避免长导读挤占模型上下文与快照 */
    private static final int GUIDE_PREVIEW_MAX = 600;
    /** 单条推荐理由预览上限 */
    private static final int REASON_PREVIEW_MAX = 120;
    /** 书单列表摘要里的简介预览上限 */
    private static final int SUMMARY_DESC_PREVIEW_MAX = 80;

    private BookListToolSupport() {
    }

    /** 书单定位结果：detail 非空为唯一命中；matches 非空表示同名书单有多个，需让用户选定 */
    record ListResolution(BookListDetailVo detail, List<BookListSummaryVo> matches) {
        boolean ambiguous() {
            return detail == null && matches != null && !matches.isEmpty();
        }
    }

    /** 书目定位结果：item 非空为唯一命中；matches 非空表示书名匹配多本，需让用户选定 */
    record ItemResolution(BookListItemVo item, String stageName, List<BookListItemVo> matches) {
        boolean ambiguous() {
            return item == null && matches != null && !matches.isEmpty();
        }
    }

    /**
     * 定位当前读者名下的已保存书单：显式 listId 优先（非本人由 Service 按 404 拒绝，不回退到标题）；
     * listId 为空时按标题在当前读者书单内精确匹配，重名返回候选。
     */
    static ListResolution resolveList(AiToolContext ctx, Long userId, Long listId, String listTitle) {
        if (listId != null) {
            return new ListResolution(ctx.bookListService.detail(userId, listId), List.of());
        }
        String title = blankToNull(listTitle);
        if (title == null) {
            throw new BusinessException(400, "缺少书单 ID 或书单标题，请先调用 listMyBookLists 查看你的书单");
        }
        String key = normalizeTitle(title);
        List<BookListSummaryVo> exact = new ArrayList<>();
        for (BookListSummaryVo summary : ctx.bookListService.listMine(userId, null)) {
            if (normalizeTitle(summary.getTitle()).equals(key)) {
                exact.add(summary);
            }
        }
        if (exact.isEmpty()) {
            throw new BusinessException(400, "未找到标题为《" + title + "》的书单，请先调用 listMyBookLists 查看你的书单");
        }
        if (exact.size() > 1) {
            return new ListResolution(null, exact);
        }
        return new ListResolution(ctx.bookListService.detail(userId, exact.get(0).getId()), List.of());
    }

    /** 同名书单候选：不执行任何写操作，让模型把候选告知用户选定 */
    static Map<String, Object> ambiguousList(List<BookListSummaryVo> matches) {
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (BookListSummaryVo summary : matches) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("listId", summary.getId());
            item.put("title", summary.getTitle());
            item.put("bookCount", summary.getBookCount());
            candidates.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("ambiguous", true);
        result.put("message", "找到 " + matches.size() + " 份同名书单，本次未执行任何操作");
        result.put("candidates", candidates);
        result.put("nextAction", "把 candidates 的 listId 与书名/数量告知用户，请用户选定一份后按 listId 重新调用；不要自行挑选");
        return result;
    }

    /** 在已校验归属的书单详情里定位条目：itemId 优先；否则按书名精确/包含匹配，命中多本返回候选 */
    static ItemResolution resolveItem(BookListDetailVo detail, Long itemId, String bookTitle) {
        List<BookListItemVo> all = allItems(detail);
        if (itemId != null) {
            for (BookListItemVo item : all) {
                if (itemId.equals(item.getItemId())) {
                    return new ItemResolution(item, stageNameOf(detail, item), List.of());
                }
            }
            throw new BusinessException(404, "书单条目不存在或不属于该书单");
        }
        String query = blankToNull(bookTitle);
        if (query == null) {
            throw new BusinessException(400, "缺少书目条目 ID 或书名，请先调用 getMyBookListDetail 查看书单详情");
        }
        String key = normalizeTitle(query);
        List<BookListItemVo> exact = new ArrayList<>();
        for (BookListItemVo item : all) {
            if (normalizeTitle(item.getTitle()).equals(key)) {
                exact.add(item);
            }
        }
        if (exact.isEmpty()) {
            for (BookListItemVo item : all) {
                String title = normalizeTitle(item.getTitle());
                if (!title.isEmpty() && (title.contains(key) || key.contains(title))) {
                    exact.add(item);
                }
            }
        }
        if (exact.isEmpty()) {
            throw new BusinessException(400, "书单中没有找到《" + query + "》，请先调用 getMyBookListDetail 核对书名");
        }
        if (exact.size() > 1) {
            return new ItemResolution(null, null, exact);
        }
        BookListItemVo hit = exact.get(0);
        return new ItemResolution(hit, stageNameOf(detail, hit), List.of());
    }

    /** 书单内书名命中多本时的候选清单 */
    static Map<String, Object> ambiguousItem(List<BookListItemVo> matches, String bookTitle) {
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (BookListItemVo item : matches) {
            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("itemId", item.getItemId());
            candidate.put("bookId", item.getBookId());
            candidate.put("title", item.getTitle());
            candidate.put("author", item.getAuthor());
            candidates.add(candidate);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("ambiguous", true);
        result.put("message", "书单中匹配到 " + matches.size() + " 本与「" + bookTitle + "」相关的图书，本次未执行任何操作");
        result.put("candidates", candidates);
        result.put("nextAction", "把 candidates 的书名与作者告知用户，请用户选定一本后按 itemId 重新调用；不要自行挑选");
        return result;
    }

    /** 阶段定位：必须属于当前书单 */
    static BookListStageVo findStage(BookListDetailVo detail, Long stageId) {
        if (stageId == null || detail == null || detail.getStages() == null) {
            return null;
        }
        for (BookListStageVo stage : detail.getStages()) {
            if (stageId.equals(stage.getId())) {
                return stage;
            }
        }
        return null;
    }

    static List<BookListItemVo> allItems(BookListDetailVo detail) {
        List<BookListItemVo> all = new ArrayList<>();
        if (detail == null || detail.getStages() == null) {
            return all;
        }
        for (BookListStageVo stage : detail.getStages()) {
            if (stage.getItems() != null) {
                all.addAll(stage.getItems());
            }
        }
        return all;
    }

    static String stageNameOf(BookListDetailVo detail, BookListItemVo target) {
        if (detail == null || detail.getStages() == null || target == null) {
            return "";
        }
        for (BookListStageVo stage : detail.getStages()) {
            if (stage.getItems() == null) {
                continue;
            }
            for (BookListItemVo item : stage.getItems()) {
                boolean same = target.getItemId() != null
                        ? target.getItemId().equals(item.getItemId())
                        : item == target;
                if (same) {
                    return stage.getName() == null ? "" : stage.getName();
                }
            }
        }
        return "";
    }

    /** 书单列表工具返回的摘要（不含封面数组，控制 token 与快照体积） */
    static Map<String, Object> summaryView(BookListSummaryVo summary) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("listId", summary.getId());
        item.put("title", summary.getTitle());
        item.put("description", preview(summary.getDescription(), SUMMARY_DESC_PREVIEW_MAX));
        item.put("source", summary.getSource());
        item.put("strategyLabel", summary.getStrategyLabel());
        item.put("bookCount", summary.getBookCount());
        item.put("completedCount", summary.getCompletedCount());
        item.put("readingCount", summary.getReadingCount());
        item.put("pendingPickupCount", summary.getPendingPickupCount());
        item.put("notStartedCount", summary.getNotStartedCount());
        item.put("progressPercent", summary.getProgressPercent());
        item.put("updateTime", dateTimeStr(summary.getUpdateTime()));
        return item;
    }

    /** 已保存书单详情投影：阶段 + 书目 + 阅读进度 + 可借状态，供模型转述与前端卡片渲染 */
    static Map<String, Object> detailView(BookListDetailVo detail) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("listId", detail.getId());
        result.put("title", detail.getTitle());
        result.put("description", detail.getDescription() == null ? "" : detail.getDescription());
        result.put("guide", preview(detail.getGuide(), GUIDE_PREVIEW_MAX));
        result.put("totalCount", detail.getTotalCount());
        result.put("completedCount", detail.getCompletedCount());
        result.put("readingCount", detail.getReadingCount());
        result.put("pendingPickupCount", detail.getPendingPickupCount());
        result.put("notStartedCount", detail.getNotStartedCount());
        result.put("progressPercent", detail.getProgressPercent());
        result.put("nextItemId", detail.getNextItemId());
        result.put("nextBookId", detail.getNextBookId());
        result.put("nextBookTitle", detail.getNextBookTitle());
        List<Map<String, Object>> stages = new ArrayList<>();
        if (detail.getStages() != null) {
            for (BookListStageVo stage : detail.getStages()) {
                Map<String, Object> stageMap = new LinkedHashMap<>();
                stageMap.put("stageId", stage.getId());
                stageMap.put("name", stage.getName() == null ? "" : stage.getName());
                stageMap.put("goal", stage.getGoal() == null ? "" : stage.getGoal());
                List<Map<String, Object>> items = new ArrayList<>();
                if (stage.getItems() != null) {
                    for (BookListItemVo item : stage.getItems()) {
                        items.add(itemView(item));
                    }
                }
                stageMap.put("items", items);
                stages.add(stageMap);
            }
        }
        result.put("stages", stages);
        return result;
    }

    private static Map<String, Object> itemView(BookListItemVo item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("itemId", item.getItemId());
        view.put("bookId", item.getBookId());
        view.put("title", item.getTitle());
        view.put("author", item.getAuthor());
        view.put("isbn", item.getIsbn());
        view.put("coverUrl", item.getCoverUrl());
        view.put("availableCount", item.getAvailableCount());
        view.put("totalCount", item.getTotalCount());
        view.put("bookStatus", item.getBookStatus());
        view.put("readingState", readingStateLabel(item.getReadingState()));
        view.put("readingStateCode", item.getReadingState() == null ? null : item.getReadingState().name());
        view.put("completed", Boolean.TRUE.equals(item.getCompleted()));
        view.put("overdue", Boolean.TRUE.equals(item.getOverdue()));
        view.put("borrowNo", item.getBorrowNo());
        view.put("dueTime", dateStr(item.getDueTime()));
        view.put("pickupDeadline", dateStr(item.getPickupDeadline()));
        view.put("reason", preview(item.getReason(), REASON_PREVIEW_MAX));
        return view;
    }

    static String readingStateLabel(BookListReadingState state) {
        if (state == null) {
            return "未开始";
        }
        return switch (state) {
            case PENDING_PICKUP -> "待取书";
            case READING -> "在读";
            case COMPLETED -> "已读完";
            default -> "未开始";
        };
    }

    static String normalizeTitle(String title) {
        return title == null ? "" : title.replaceAll("[\\s\\u3000《》]", "");
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    static String preview(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen) + "…";
    }

    static String dateStr(LocalDateTime time) {
        return time == null ? null : time.toLocalDate().toString();
    }

    static String dateTimeStr(LocalDateTime time) {
        return time == null ? null : time.toString().replace('T', ' ');
    }

    /* ---------- 写工具共用的参数校验与解析（Service 层仍会再校验一次，双保险） ---------- */

    static String validateTitle(String raw) {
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

    static String validateStageName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.length() > BookListLimits.STAGE_NAME_MAX_LEN) {
            throw new BusinessException(400, "阶段名称不能超过 " + BookListLimits.STAGE_NAME_MAX_LEN + " 字");
        }
        if (name.matches(".*\\p{Cntrl}.*")) {
            throw new BusinessException(400, "阶段名称不能包含换行或控制字符");
        }
        return name;
    }

    static String validateLimited(String raw, int maxLen, String label) {
        String text = raw == null ? "" : raw.trim();
        if (text.length() > maxLen) {
            throw new BusinessException(400, label + "不能超过 " + maxLen + " 字");
        }
        return text;
    }

    /** 解析英文/中文逗号或分号分隔的图书 ID 字符串，去重并校验批量上限 */
    static List<Long> parseBookIds(String raw) {
        List<Long> ids = new ArrayList<>();
        if (raw != null && !raw.isBlank()) {
            for (String token : raw.split("[,，;；\\s]+")) {
                String text = token.trim();
                if (text.isEmpty()) {
                    continue;
                }
                try {
                    long id = Long.parseLong(text);
                    if (!ids.contains(id)) {
                        ids.add(id);
                    }
                } catch (NumberFormatException e) {
                    throw new BusinessException(400, "图书 ID 格式不正确：" + text
                            + "（请传 queryBooks 返回的数字 id，多个用英文逗号分隔）");
                }
            }
        }
        if (ids.isEmpty()) {
            throw new BusinessException(400, "请提供要添加的图书 ID（来自 queryBooks 返回的 id，多个用英文逗号分隔）");
        }
        if (ids.size() > BookListLimits.MAX_ADD_BATCH) {
            throw new BusinessException(400, "一次最多添加 " + BookListLimits.MAX_ADD_BATCH + " 本图书");
        }
        return ids;
    }

    /** 添加前先核实图书存在且在架，避免让用户在无效书目上确认授权卡 */
    static Map<Long, Book> loadBooksOrThrow(AiToolContext ctx, List<Long> ids) {
        Map<Long, Book> books = new LinkedHashMap<>();
        for (Long id : ids) {
            Book book = ctx.bookMapper.selectById(id);
            if (book == null) {
                throw new BusinessException(400, "图书 ID " + id + " 不存在，请先调用 queryBooks 核实后再添加");
            }
            if (book.getStatus() == null || book.getStatus() != EnabledStatus.ENABLED) {
                throw new BusinessException(400, "《" + book.getTitle() + "》已下架，无法加入书单");
            }
            books.put(id, book);
        }
        return books;
    }

    static String joinIds(List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    static Map<String, Object> unchanged(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("unchanged", true);
        m.put("message", message);
        return m;
    }
}
