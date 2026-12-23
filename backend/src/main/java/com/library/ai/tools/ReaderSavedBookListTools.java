package com.library.ai.tools;

import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListSummaryVo;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 读者已保存书单（「我的书单」）的读取工具：列书单、看书单详情。
 * <p>
 * 与 {@link ReaderBookListTools}（AI 书单草稿的生成/调整/保存）分开：草稿只是预览，
 * 已保存书单是正式数据，读写都必须走服务端按 userId 校验归属的 Service。
 * 所有工具只使用会话烘焙的 userId，不接受模型传入用户标识；书单不存在或非本人由 Service 返回 404。
 */
public class ReaderSavedBookListTools extends BaseLibraryTools {

    public ReaderSavedBookListTools(Long userId, Integer userType, AiToolContext ctx) {
        super(userId, userType, ctx);
    }

    /**
     * 查询当前读者已保存的书单列表。
     */
    @Tool("查询当前读者已保存到「我的书单」的书单列表（不含未保存的 AI 书单草稿）。"
            + "当读者说「我的书单有哪些」「看看我的书单」或要管理已保存书单时调用；"
            + "返回每份书单的 listId、标题、简介、书目数、阅读进度与更新时间。"
            + "后续查看详情、编辑、删除或借阅书单里的图书，都必须先拿到 listId；"
            + "listId 只能来自本工具或 getMyBookListDetail 的返回，禁止猜测。")
    public Map<String, Object> listMyBookLists() {
        return withEvent("listMyBookLists", "查询我的书单", v -> {
            List<BookListSummaryVo> list = ctx.bookListService.listMine(userId, null);
            List<Map<String, Object>> items = new ArrayList<>();
            for (BookListSummaryVo summary : list) {
                items.add(BookListToolSupport.summaryView(summary));
            }
            Map<String, Object> result = result(list.size(), items);
            result.put("nextStep", list.isEmpty()
                    ? "当前读者还没有保存任何书单。可先用 generateBookList 生成书单草稿，再保存到我的书单。"
                    : "以上是读者已保存的书单（按更新时间倒序）。查看某份书单的导读、阶段与书目请调用 "
                    + "getMyBookListDetail(listId)；修改/删除/借阅前先获取详情并核对内容，不要猜测书单 ID 或书目。");
            return result;
        });
    }

    /**
     * 查看当前读者某份已保存书单的详情。
     */
    @Tool("查看当前读者某份已保存书单的完整详情：导读、阅读线阶段、每本书的 itemId/bookId/书名/作者/ISBN/"
            + "可借册数/阅读状态/当前借阅码/应还或取书截止时间/推荐理由，以及阅读进度与下一本建议。"
            + "listId 来自 listMyBookLists 返回；跨轮不记得 listId 时可直接传 listTitle"
            + "（仅在当前读者书单内匹配，重名会返回候选），或先调用 listMyBookLists；禁止猜测 ID。"
            + "借阅书单里的图书前必须先调用本工具拿到准确的 title 与 isbn，再用 applyBorrow 办理；"
            + "编辑/删除书单前也先用本工具核对 listId、itemId、stageId 与最新内容。")
    public Map<String, Object> getMyBookListDetail(
            @P(value = "已保存书单 ID，来自 listMyBookLists 返回，可省略", required = false) Long listId,
            @P(value = "书单标题（不知道 listId 时可传，仅在当前读者书单内匹配；重名会返回候选），可省略",
                    required = false) String listTitle) {
        BookListToolSupport.ListResolution resolution = BookListToolSupport.resolveList(ctx, userId, listId, listTitle);
        if (resolution.ambiguous()) {
            return BookListToolSupport.ambiguousList(resolution.matches());
        }
        BookListDetailVo detail = resolution.detail();
        return withEvent("getMyBookListDetail", "书单《" + detail.getTitle() + "》", v -> {
            Map<String, Object> result = BookListToolSupport.detailView(detail);
            result.put("nextStep", "以上是已保存书单《" + detail.getTitle() + "》的最新内容（共 "
                    + detail.getTotalCount() + " 本，" + detail.getProgressPercent() + "% 已读完）。"
                    + "读者要求修改书单信息/阶段/书目/顺序时，用返回的 listId、itemId、stageId 调用 "
                    + "updateBookListInfo / updateBookListStage / addBookListItems / updateBookListItem / "
                    + "removeBookListItem / deleteBookList（写操作会弹出授权卡，确认前不要声称已完成）；"
                    + "借阅其中某本时用该条目的 title 与 isbn 调用 applyBorrow。只能转述本工具返回的书目，禁止编造。");
            return result;
        });
    }
}
