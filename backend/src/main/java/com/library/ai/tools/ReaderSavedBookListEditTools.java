package com.library.ai.tools;

import com.library.book.entity.Book;
import com.library.booklist.dto.BookListAddItemsRequest;
import com.library.booklist.dto.BookListAddResultVo;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemVo;
import com.library.booklist.dto.BookListStageVo;
import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 读者已保存书单（「我的书单」）的编辑工具：改书单信息/阶段、增删书目、调整理由与位置、删除书单。
 * <p>
 * 全部是写操作，必须登记在 {@link AiToolRegistry#WRITE_TOOLS} 并走 {@link #withWriteEvent} 授权门禁；
 * 确认前先完成服务端归属与参数预校验（书单/条目/阶段必须属于当前读者），避免用户在无效操作上白确认。
 * 授权卡确认后只使用服务端保存的 args 重新校验并执行（客户端只回传令牌）。
 */
public class ReaderSavedBookListEditTools extends BaseLibraryTools {

    private static final int ROW_PREVIEW_LEN = 40;
    private static final int ROW_LIST_LIMIT = 6;

    public ReaderSavedBookListEditTools(Long userId, Integer userType, AiToolContext ctx) {
        super(userId, userType, ctx);
    }

    /**
     * 修改已保存书单的标题/简介/导读（写操作）。
     */
    @Tool("【修改书单信息·写操作】修改读者已保存书单（「我的书单」）的标题、简介或导读。"
            + "当读者要求给已保存书单改名、改简介或导读时调用；系统会弹出授权卡，由读者确认后才生效。"
            + "listId 必须来自 listMyBookLists / getMyBookListDetail 返回；跨轮不记得时先调用 listMyBookLists，"
            + "或直接传 listTitle（仅在当前读者书单内匹配，重名会返回候选）；禁止猜测数字 ID。"
            + "title/description/guide 只传需要修改的字段：description、guide 传空字符串表示清空，未传字段保持原值。"
            + "未收到成功回执前禁止声称已修改。")
    public Map<String, Object> updateBookListInfo(
            @P(value = "已保存书单 ID，来自 listMyBookLists/getMyBookListDetail，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传，仅在当前读者书单内匹配，重名会返回候选），可省略",
                    required = false) String listTitle,
            @P(value = "新标题，不修改则省略", required = false) String title,
            @P(value = "新简介，不修改则省略；传空字符串清空", required = false) String description,
            @P(value = "新导读，不修改则省略；传空字符串清空", required = false) String guide) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        if (title == null && description == null && guide == null) {
            throw new BusinessException(400, "请提供要修改的书单标题、简介或导读");
        }
        String nextTitle = title == null ? null : BookListToolSupport.validateTitle(title);
        String nextDescription = description == null ? null
                : BookListToolSupport.validateLimited(description, BookListLimits.DESCRIPTION_MAX_LEN, "书单简介");
        String nextGuide = guide == null ? null
                : BookListToolSupport.validateLimited(guide, BookListLimits.GUIDE_MAX_LEN, "导读");
        if (nextTitle == null && nextDescription == null && nextGuide == null) {
            throw new BusinessException(400, "请提供要修改的书单标题、简介或导读");
        }
        if (nextTitle != null && Objects.equals(nextTitle, detail.getTitle())
                && nextDescription == null && nextGuide == null) {
            return BookListToolSupport.unchanged("书单标题没有变化，无需修改");
        }
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        if (nextTitle != null) {
            rows.add(row("标题", detail.getTitle() + " → " + nextTitle));
        }
        if (nextDescription != null) {
            rows.add(row("简介", preview(detail.getDescription()) + " → "
                    + (nextDescription.isEmpty() ? "清空" : preview(nextDescription))));
        }
        if (nextGuide != null) {
            rows.add(row("导读", nextGuide.isEmpty() ? "清空" : preview(nextGuide)));
        }
        Long targetId = detail.getId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetId);
        args.put("title", nextTitle);
        args.put("description", nextDescription);
        args.put("guide", nextGuide);
        final String finalTitle = nextTitle;
        final String finalDescription = nextDescription;
        final String finalGuide = nextGuide;
        return withWriteEvent("updateBookListInfo", "修改书单《" + detail.getTitle() + "》信息", rows, args,
                v -> doUpdateBookListInfo(targetId, finalTitle, finalDescription, finalGuide));
    }

    /** 执行已确认的书单信息修改 */
    public Map<String, Object> updateBookListInfoConfirmed(Long listId, String title, String description, String guide) {
        return doUpdateBookListInfo(listId, title, description, guide);
    }

    private Map<String, Object> doUpdateBookListInfo(Long listId, String title, String description, String guide) {
        BookListDetailVo updated = ctx.bookListManageService.updatePartial(userId, listId, title, description, guide);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", updated.getId());
        m.put("title", updated.getTitle());
        m.put("totalCount", updated.getTotalCount());
        m.put("message", "书单信息已更新：《" + updated.getTitle() + "》");
        m.put("nextAction", "向读者确认书单已更新并说明修改内容；不要再次调用本工具重复修改");
        return m;
    }

    /**
     * 修改书单阶段名称/目标（写操作）。
     */
    @Tool("【修改书单阶段·写操作】修改已保存书单某个阶段的名称或阅读目标。"
            + "当读者要求改阶段名称/阶段目标时调用；系统会弹出授权卡，确认后生效。"
            + "listId 与 stageId 必须来自 listMyBookLists / getMyBookListDetail 返回（stageId 见详情 stages[].stageId），"
            + "禁止猜测；不知道时先调用 listMyBookLists / getMyBookListDetail。"
            + "name、goal 只传需要修改的字段，未传保持原值；未收到成功回执前禁止声称已修改。")
    public Map<String, Object> updateBookListStage(
            @P(value = "已保存书单 ID，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传），可省略", required = false) String listTitle,
            @P("阶段 ID，来自 getMyBookListDetail 返回的 stages[].stageId，禁止猜测") Long stageId,
            @P(value = "新的阶段名称，不修改则省略", required = false) String name,
            @P(value = "新的阶段阅读目标，不修改则省略", required = false) String goal) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        if (stageId == null) {
            throw new BusinessException(400, "缺少阶段 ID，请先调用 getMyBookListDetail 查看书单阶段");
        }
        BookListStageVo stage = BookListToolSupport.findStage(detail, stageId);
        if (stage == null) {
            throw new BusinessException(404, "阶段不存在或不属于该书单");
        }
        if (name == null && goal == null) {
            throw new BusinessException(400, "请提供要修改的阶段名称或目标");
        }
        String nextName = name == null ? null : BookListToolSupport.validateStageName(name);
        String nextGoal = goal == null ? null
                : BookListToolSupport.validateLimited(goal, BookListLimits.STAGE_GOAL_MAX_LEN, "阶段目标");
        String oldName = stage.getName() == null ? "" : stage.getName();
        String oldGoal = stage.getGoal() == null ? "" : stage.getGoal();
        String mergedName = nextName == null ? oldName : nextName;
        String mergedGoal = nextGoal == null ? oldGoal : nextGoal;
        if (Objects.equals(mergedName, oldName) && Objects.equals(mergedGoal, oldGoal)) {
            return BookListToolSupport.unchanged("阶段内容没有变化，无需修改");
        }
        String stageLabel = oldName.isBlank() ? "未命名阶段" : oldName;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        rows.add(row("阶段", stageLabel));
        if (nextName != null && !Objects.equals(nextName, oldName)) {
            rows.add(row("阶段名称", stageLabel + " → " + (nextName.isBlank() ? "（空）" : nextName)));
        }
        if (nextGoal != null && !Objects.equals(nextGoal, oldGoal)) {
            rows.add(row("阶段目标", preview(oldGoal) + " → " + preview(nextGoal)));
        }
        Long targetListId = detail.getId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetListId);
        args.put("stageId", stageId);
        args.put("name", nextName);
        args.put("goal", nextGoal);
        final String finalName = nextName;
        final String finalGoal = nextGoal;
        return withWriteEvent("updateBookListStage", "修改书单《" + detail.getTitle() + "》阶段", rows, args,
                v -> doUpdateBookListStage(targetListId, stageId, finalName, finalGoal));
    }

    /** 执行已确认的阶段修改 */
    public Map<String, Object> updateBookListStageConfirmed(Long listId, Long stageId, String name, String goal) {
        return doUpdateBookListStage(listId, stageId, name, goal);
    }

    private Map<String, Object> doUpdateBookListStage(Long listId, Long stageId, String name, String goal) {
        BookListDetailVo updated = ctx.bookListManageService.updateStage(userId, listId, stageId, name, goal);
        BookListStageVo stage = BookListToolSupport.findStage(updated, stageId);
        String stageName = stage == null || stage.getName() == null || stage.getName().isBlank()
                ? "未命名阶段" : stage.getName();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", updated.getId());
        m.put("stageId", stageId);
        m.put("title", updated.getTitle());
        m.put("stageName", stageName);
        m.put("message", "书单《" + updated.getTitle() + "》的阶段「" + stageName + "」已更新");
        m.put("nextAction", "向读者确认阶段已更新并说明修改内容；不要再次调用本工具重复修改");
        return m;
    }

    /**
     * 向已保存书单添加图书（写操作）。
     */
    @Tool("【添加书单图书·写操作】向读者已保存书单添加一本或多本图书。"
            + "当读者要求给已保存书单加书/补一本时调用；系统会弹出授权卡，确认后才加入。"
            + "bookIds 必须是先用 queryBooks 检索确认后拿到的馆藏图书数字 id，多个用英文逗号分隔，禁止编造；"
            + "stageId 来自 getMyBookListDetail 返回（省略时加入第一个阶段）；reason 为新增书目的推荐理由，可省略。"
            + "已在书单中的书会跳过；一次最多添加 " + BookListLimits.MAX_ADD_BATCH + " 本；未收到成功回执前禁止声称已添加。")
    public Map<String, Object> addBookListItems(
            @P(value = "已保存书单 ID，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传），可省略", required = false) String listTitle,
            @P("要添加的图书 ID，来自 queryBooks 返回的 id；多个用英文逗号分隔，禁止编造") String bookIds,
            @P(value = "目标阶段 ID，来自 getMyBookListDetail 的 stages[].stageId，可省略（默认第一个阶段）",
                    required = false) Long stageId,
            @P(value = "新增书目的推荐理由，可省略", required = false) String reason) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        List<Long> requested = BookListToolSupport.parseBookIds(bookIds);
        String normalizedReason = reason == null ? ""
                : BookListToolSupport.validateLimited(reason, BookListLimits.REASON_MAX_LEN, "推荐理由");
        BookListStageVo targetStage;
        if (stageId != null) {
            targetStage = BookListToolSupport.findStage(detail, stageId);
            if (targetStage == null) {
                throw new BusinessException(404, "目标阶段不存在或不属于该书单");
            }
        } else {
            targetStage = detail.getStages() == null || detail.getStages().isEmpty()
                    ? null : detail.getStages().get(0);
        }
        Set<Long> existingBookIds = new HashSet<>();
        for (BookListItemVo item : BookListToolSupport.allItems(detail)) {
            if (item.getBookId() != null) {
                existingBookIds.add(item.getBookId());
            }
        }
        List<Long> newIds = new ArrayList<>();
        List<Long> skippedIds = new ArrayList<>();
        for (Long id : requested) {
            if (existingBookIds.contains(id)) {
                skippedIds.add(id);
            } else {
                newIds.add(id);
            }
        }
        if (newIds.isEmpty()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", true);
            m.put("addedCount", 0);
            m.put("skippedBookIds", skippedIds);
            m.put("message", "所选图书均已在书单中，无需重复添加");
            return m;
        }
        Map<Long, Book> books = BookListToolSupport.loadBooksOrThrow(ctx, newIds);
        String stageLabel = targetStage == null || targetStage.getName() == null || targetStage.getName().isBlank()
                ? "默认阶段" : targetStage.getName();
        List<String> titles = new ArrayList<>();
        for (Long id : newIds) {
            titles.add("《" + books.get(id).getTitle() + "》");
        }
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        rows.add(row("目标阶段", stageLabel));
        rows.add(row("新增书目（" + newIds.size() + " 本）", joinLimited(titles)));
        if (!skippedIds.isEmpty()) {
            rows.add(row("已在书单跳过", skippedIds.size() + " 本"));
        }
        if (!normalizedReason.isEmpty()) {
            rows.add(row("推荐理由", preview(normalizedReason)));
        }
        Long targetListId = detail.getId();
        String joinedIds = BookListToolSupport.joinIds(newIds);
        Long effectiveStageId = targetStage == null ? null : targetStage.getId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetListId);
        args.put("bookIds", joinedIds);
        args.put("stageId", effectiveStageId);
        args.put("reason", normalizedReason);
        String title = "向书单《" + detail.getTitle() + "》添加 " + newIds.size() + " 本图书";
        return withWriteEvent("addBookListItems", title, rows, args,
                v -> doAddBookListItems(targetListId, joinedIds, effectiveStageId, normalizedReason));
    }

    /** 执行已确认的添加书目 */
    public Map<String, Object> addBookListItemsConfirmed(Long listId, String bookIds, Long stageId, String reason) {
        return doAddBookListItems(listId, bookIds, stageId, reason);
    }

    private Map<String, Object> doAddBookListItems(Long listId, String bookIds, Long stageId, String reason) {
        List<Long> ids = BookListToolSupport.parseBookIds(bookIds);
        BookListAddItemsRequest req = new BookListAddItemsRequest();
        req.setBookIds(ids);
        req.setStageId(stageId);
        req.setReason(reason == null ? "" : reason);
        BookListAddResultVo vo = ctx.bookListService.addItems(userId, listId, req);
        int added = vo.getAddedCount() == null ? 0 : vo.getAddedCount();
        int skipped = vo.getSkippedBookIds() == null ? 0 : vo.getSkippedBookIds().size();
        int read = vo.getAlreadyReadBookIds() == null ? 0 : vo.getAlreadyReadBookIds().size();
        StringBuilder msg = new StringBuilder(added > 0
                ? "已向书单添加 " + added + " 本图书" : "所选图书均已在书单中，未新增图书");
        if (skipped > 0) {
            msg.append("，跳过 ").append(skipped).append(" 本已存在");
        }
        if (read > 0) {
            msg.append("，其中 ").append(read).append(" 本已读过将直接计入完成");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", listId);
        m.put("addedCount", added);
        m.put("skippedBookIds", vo.getSkippedBookIds());
        m.put("alreadyReadBookIds", vo.getAlreadyReadBookIds());
        m.put("message", msg.toString());
        m.put("nextAction", added > 0
                ? "向读者确认已添加的书目与数量；如需继续调整可再调用其他书单工具，不要重复提交同一批图书"
                : "如实告知读者这些图书已在书单中，不要重复调用");
        return m;
    }

    /**
     * 修改已保存书单中的单条书目：推荐理由、所属阶段或阶段内顺序（写操作）。
     */
    @Tool("【调整书单书目·写操作】修改已保存书单中某一本书的推荐理由，或调整它所属的阶段与顺序位置。"
            + "当读者要求改某本书的推荐理由、换到别的阶段、上移/下移到某位置时调用；系统会弹出授权卡确认。"
            + "listId、itemId、stageId 必须来自 listMyBookLists / getMyBookListDetail 返回；"
            + "也可用 bookTitle 定位书单内的书（书名来自详情，命中多本会返回候选，禁止自行挑选）。"
            + "reason、targetStageId、position 只传需要修改的项：position 为阶段内第几位（从 1 开始，省略表示移到阶段末尾）。"
            + "未收到成功回执前禁止声称已调整。")
    public Map<String, Object> updateBookListItem(
            @P(value = "已保存书单 ID，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传），可省略", required = false) String listTitle,
            @P(value = "书目条目 ID，来自 getMyBookListDetail 返回的 itemId，可省略（可用 bookTitle 定位）",
                    required = false) Long itemId,
            @P(value = "书单内的书名，来自 getMyBookListDetail，可省略（itemId 不知道时用）",
                    required = false) String bookTitle,
            @P(value = "新的推荐理由，不修改则省略；传空字符串清空", required = false) String reason,
            @P(value = "目标阶段 ID，来自 getMyBookListDetail 的 stages[].stageId，不移动则省略",
                    required = false) Long targetStageId,
            @P(value = "目标阶段内第几位，从 1 开始；省略表示该阶段末尾", required = false) Integer position) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        BookListToolSupport.ItemResolution itemResolution = BookListToolSupport.resolveItem(detail, itemId, bookTitle);
        if (itemResolution.ambiguous()) {
            return BookListToolSupport.ambiguousItem(itemResolution.matches(), bookTitle);
        }
        BookListItemVo item = itemResolution.item();
        boolean changeReason = reason != null;
        boolean move = targetStageId != null || position != null;
        if (!changeReason && !move) {
            throw new BusinessException(400, "请提供要修改的推荐理由、目标阶段或位置");
        }
        String normalizedReason = changeReason
                ? BookListToolSupport.validateLimited(reason, BookListLimits.REASON_MAX_LEN, "推荐理由") : null;
        if (changeReason && !move
                && normalizedReason.equals(item.getReason() == null ? "" : item.getReason().trim())) {
            return BookListToolSupport.unchanged("推荐理由没有变化，无需修改");
        }
        if (position != null && position < 1) {
            throw new BusinessException(400, "目标位置必须从 1 开始");
        }
        Long currentStageId = stageIdOf(detail, item);
        Long destStageId = targetStageId != null ? targetStageId : currentStageId;
        if (move) {
            if (targetStageId != null && BookListToolSupport.findStage(detail, targetStageId) == null) {
                throw new BusinessException(404, "目标阶段不存在或不属于该书单");
            }
            if (destStageId == null) {
                throw new BusinessException(409, "未找到该书目所属阶段，请刷新书单后重试");
            }
            if (position != null) {
                int remaining = 0;
                BookListStageVo destStage = BookListToolSupport.findStage(detail, destStageId);
                if (destStage != null && destStage.getItems() != null) {
                    for (BookListItemVo other : destStage.getItems()) {
                        if (!Objects.equals(other.getItemId(), item.getItemId())) {
                            remaining++;
                        }
                    }
                }
                if (position > remaining + 1) {
                    throw new BusinessException(400, "目标位置超出范围（1-" + (remaining + 1) + "）");
                }
            }
        }
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        rows.add(row("书目", "《" + item.getTitle() + "》"));
        if (changeReason) {
            rows.add(row("推荐理由", preview(item.getReason()) + " → "
                    + (normalizedReason.isEmpty() ? "清空" : preview(normalizedReason))));
        }
        if (move) {
            BookListStageVo destStage = BookListToolSupport.findStage(detail, destStageId);
            String stageLabel = destStage == null || destStage.getName() == null || destStage.getName().isBlank()
                    ? "默认阶段" : destStage.getName();
            String posLabel = position == null ? "阶段末尾" : "第 " + position + " 位";
            rows.add(row("调整位置", itemResolution.stageName() + " → " + stageLabel + " " + posLabel));
        }
        Long targetListId = detail.getId();
        Long targetItemId = item.getItemId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetListId);
        args.put("itemId", targetItemId);
        args.put("reason", normalizedReason);
        args.put("targetStageId", targetStageId);
        args.put("position", position);
        final String finalReason = normalizedReason;
        return withWriteEvent("updateBookListItem",
                "调整书单《" + detail.getTitle() + "》中的《" + item.getTitle() + "》", rows, args,
                v -> doUpdateBookListItem(targetListId, targetItemId, finalReason, targetStageId, position));
    }

    /** 执行已确认的书目调整 */
    public Map<String, Object> updateBookListItemConfirmed(Long listId, Long itemId, String reason,
                                                           Long targetStageId, Integer position) {
        return doUpdateBookListItem(listId, itemId, reason, targetStageId, position);
    }

    private Map<String, Object> doUpdateBookListItem(Long listId, Long itemId, String reason,
                                                     Long targetStageId, Integer position) {
        BookListDetailVo detail = ctx.bookListService.detail(userId, listId);
        BookListToolSupport.ItemResolution itemResolution = BookListToolSupport.resolveItem(detail, itemId, null);
        String bookTitle = itemResolution.item().getTitle();
        BookListDetailVo updated = ctx.bookListManageService.updateItem(userId, listId, itemId, reason,
                targetStageId, position);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", updated.getId());
        m.put("itemId", itemId);
        m.put("bookTitle", bookTitle);
        m.put("message", "已将书单《" + updated.getTitle() + "》中的《" + bookTitle + "》调整完成");
        m.put("nextAction", "向读者确认调整结果；不要再次调用本工具重复调整同一项");
        return m;
    }

    /**
     * 从已保存书单移除一本书（写操作）。
     */
    @Tool("【移除书单图书·写操作】把一本书从读者已保存书单中移除（不会删除图书本身，也不会删除书单）。"
            + "当读者要求把书单里的某本书删掉/移出时调用；系统会弹出授权卡确认。"
            + "listId、itemId 来自 listMyBookLists / getMyBookListDetail；也可用 bookTitle（书单内重名会返回候选）。"
            + "未收到成功回执前禁止声称已移除。")
    public Map<String, Object> removeBookListItem(
            @P(value = "已保存书单 ID，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传），可省略", required = false) String listTitle,
            @P(value = "书目条目 ID，来自 getMyBookListDetail，可省略（可用 bookTitle 定位）",
                    required = false) Long itemId,
            @P(value = "书单内要移除的书名，来自 getMyBookListDetail，可省略", required = false) String bookTitle) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        BookListToolSupport.ItemResolution itemResolution = BookListToolSupport.resolveItem(detail, itemId, bookTitle);
        if (itemResolution.ambiguous()) {
            return BookListToolSupport.ambiguousItem(itemResolution.matches(), bookTitle);
        }
        BookListItemVo item = itemResolution.item();
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        rows.add(row("移除书目", "《" + item.getTitle() + "》"));
        if (itemResolution.stageName() != null && !itemResolution.stageName().isBlank()) {
            rows.add(row("所在阶段", itemResolution.stageName()));
        }
        rows.add(row("说明", "仅从书单移除，不删除馆藏图书与借阅记录"));
        Long targetListId = detail.getId();
        Long targetItemId = item.getItemId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetListId);
        args.put("itemId", targetItemId);
        return withWriteEvent("removeBookListItem", "从书单《" + detail.getTitle() + "》移除《" + item.getTitle() + "》",
                rows, args, v -> doRemoveBookListItem(targetListId, targetItemId));
    }

    /** 执行已确认的移除书目 */
    public Map<String, Object> removeBookListItemConfirmed(Long listId, Long itemId) {
        return doRemoveBookListItem(listId, itemId);
    }

    private Map<String, Object> doRemoveBookListItem(Long listId, Long itemId) {
        // 确认前重新查归属与条目，避免卡签发后书单/条目已被删除或变更
        BookListDetailVo detail = ctx.bookListService.detail(userId, listId);
        BookListToolSupport.ItemResolution itemResolution = BookListToolSupport.resolveItem(detail, itemId, null);
        String bookTitle = itemResolution.item().getTitle();
        ctx.bookListService.removeItem(userId, listId, itemId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", listId);
        m.put("itemId", itemId);
        m.put("bookTitle", bookTitle);
        m.put("message", "已将《" + bookTitle + "》从书单《" + detail.getTitle() + "》移除");
        m.put("nextAction", "向读者确认已移除该书；如还要添加其他书可继续调用 addBookListItems");
        return m;
    }

    /**
     * 删除整个已保存书单（写操作，不可恢复）。
     */
    @Tool("【删除书单·写操作】删除读者已保存的整份书单（阶段与书目一并删除，不可恢复）。"
            + "仅在读者明确要求删除某份书单时调用；系统会弹出授权卡，确认后才删除。"
            + "调用前向读者复述书单标题与书目数量；listId 必须来自 listMyBookLists / getMyBookListDetail，"
            + "跨轮不知道时可传 listTitle（仅当前读者书单内匹配，重名会返回候选），禁止猜测 ID。"
            + "未收到成功回执前禁止声称已删除。")
    public Map<String, Object> deleteBookList(
            @P(value = "已保存书单 ID，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传），可省略", required = false) String listTitle) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单", "《" + detail.getTitle() + "》"));
        rows.add(row("书目数量", (detail.getTotalCount() == null ? 0 : detail.getTotalCount()) + " 本"));
        rows.add(row("注意", "删除后不可恢复：书单及其阶段、书目将一并删除"));
        Long targetListId = detail.getId();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("listId", targetListId);
        return withWriteEvent("deleteBookList", "删除书单《" + detail.getTitle() + "》", rows, args,
                v -> doDeleteBookList(targetListId));
    }

    /** 执行已确认的删除书单 */
    public Map<String, Object> deleteBookListConfirmed(Long listId) {
        return doDeleteBookList(listId);
    }

    private Map<String, Object> doDeleteBookList(Long listId) {
        BookListDetailVo detail = ctx.bookListService.detail(userId, listId);
        String title = detail.getTitle();
        int total = detail.getTotalCount() == null ? 0 : detail.getTotalCount();
        ctx.bookListService.delete(userId, listId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("listId", listId);
        m.put("deletedTitle", title);
        m.put("totalCount", total);
        m.put("message", "书单《" + title + "》（共 " + total + " 本）已删除");
        m.put("nextAction", "向读者确认书单已删除；不要重复调用 deleteBookList");
        return m;
    }

    /* ---------- 展示与定位辅助 ---------- */

    private Long stageIdOf(BookListDetailVo detail, BookListItemVo target) {
        if (detail.getStages() == null || target == null) {
            return null;
        }
        for (BookListStageVo stage : detail.getStages()) {
            if (stage.getItems() == null) {
                continue;
            }
            for (BookListItemVo item : stage.getItems()) {
                if (Objects.equals(item.getItemId(), target.getItemId())) {
                    return stage.getId();
                }
            }
        }
        return null;
    }

    private String joinLimited(List<String> values) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(values.size(), ROW_LIST_LIMIT);
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(values.get(i));
        }
        if (values.size() > limit) {
            sb.append(" 等 ").append(values.size()).append(" 本");
        }
        return sb.toString();
    }

    private String preview(String text) {
        return BookListToolSupport.preview(text, ROW_PREVIEW_LEN);
    }
}
