package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import com.library.booklist.dto.BookListAddItemsRequest;
import com.library.booklist.dto.BookListAddResultVo;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemVo;
import com.library.booklist.dto.BookListStageVo;
import com.library.booklist.dto.BookListSummaryVo;
import com.library.booklist.service.BookListManageService;
import com.library.booklist.service.BookListReadingState;
import com.library.booklist.service.BookListService;
import com.library.common.EnabledStatus;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 已保存书单 AI 工具单测：查询工具的快照类型与歧义候选、写工具的授权门禁参数与边界校验、
 * 确认后的二次归属校验与执行结果。
 */
class ReaderSavedBookListToolsTest {

    private static final long USER_ID = 7L;
    private static final long LIST_ID = 10L;
    private static final long STAGE_1 = 50L;
    private static final long STAGE_2 = 51L;

    private static AiToolContext ctx(BookListService service, BookListManageService manage,
                                     BookMapper bookMapper) {
        return new AiToolContext(null, bookMapper, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, new ObjectMapper(),
                null, service, manage);
    }

    private static BookListSummaryVo summary(long id, String title) {
        BookListSummaryVo vo = new BookListSummaryVo();
        vo.setId(id);
        vo.setTitle(title);
        vo.setDescription("简介");
        vo.setSource(1);
        vo.setBookCount(2);
        vo.setCompletedCount(0);
        vo.setReadingCount(0);
        vo.setPendingPickupCount(0);
        vo.setNotStartedCount(2);
        vo.setProgressPercent(0);
        return vo;
    }

    private static BookListItemVo itemVo(long itemId, long bookId, String title, String isbn,
                                          int available, BookListReadingState state) {
        BookListItemVo item = new BookListItemVo();
        item.setItemId(itemId);
        item.setBookId(bookId);
        item.setTitle(title);
        item.setAuthor("刘慈欣");
        item.setIsbn(isbn);
        item.setAvailableCount(available);
        item.setTotalCount(3);
        item.setBookStatus(1);
        item.setReadingState(state);
        item.setCompleted(state == BookListReadingState.COMPLETED);
        item.setOverdue(false);
        item.setReason("推荐理由");
        return item;
    }

    private static BookListDetailVo detail() {
        BookListDetailVo detail = new BookListDetailVo();
        detail.setId(LIST_ID);
        detail.setTitle("科幻入门");
        detail.setDescription("简介");
        detail.setGuide("## 导读\n从三体开始读");
        detail.setTotalCount(2);
        detail.setCompletedCount(0);
        detail.setReadingCount(1);
        detail.setPendingPickupCount(0);
        detail.setNotStartedCount(1);
        detail.setProgressPercent(0);
        detail.setNextBookTitle("三体");
        BookListStageVo stage1 = new BookListStageVo();
        stage1.setId(STAGE_1);
        stage1.setName("阶段一");
        stage1.setGoal("入门");
        stage1.getItems().add(itemVo(100L, 1L, "三体", "9781", 2, BookListReadingState.NOT_STARTED));
        BookListStageVo stage2 = new BookListStageVo();
        stage2.setId(STAGE_2);
        stage2.setName("阶段二");
        stage2.setGoal("进阶");
        stage2.getItems().add(itemVo(101L, 2L, "三体·黑暗森林", "9782", 0, BookListReadingState.READING));
        detail.setStages(new ArrayList<>(List.of(stage1, stage2)));
        return detail;
    }

    private static Book book(long id, String title, int status) {
        Book book = new Book();
        book.setId(id);
        book.setTitle(title);
        book.setStatus(status);
        return book;
    }

    private static List<String> flatRows(List<Map<String, String>> rows) {
        return rows.stream().map(r -> r.get("key") + "=" + r.get("value")).toList();
    }

    @Test
    @DisplayName("列书单：返回清单与 nextStep，事件快照标记 booklist_summary")
    void listMyBookListsReturnsSummarySnapshot() {
        BookListService service = mock(BookListService.class);
        when(service.listMine(USER_ID, null)).thenReturn(List.of(summary(10L, "科幻入门"), summary(11L, "历史")));
        ReaderSavedBookListTools tools = new ReaderSavedBookListTools(USER_ID, 2, ctx(service, null, null));
        List<String[]> events = new ArrayList<>();
        tools.setEventEmitter((name, phase, detail, data) -> {
            events.add(new String[]{name, phase, detail, data});
            return "end".equals(phase) ? "c1" : null;
        });

        Map<String, Object> result = tools.listMyBookLists();

        assertThat(result).containsEntry("total", 2).containsKey("items").containsKey("nextStep");
        assertThat(events).hasSize(2);
        assertThat(events.get(1)[3]).contains("\"type\":\"booklist_summary\"")
                .contains("\"listId\":10").contains("科幻入门");
    }

    @Test
    @DisplayName("书单详情：返回进度/阶段/书目/可借状态，快照标记 booklist_saved 并给出借阅引导")
    void getMyBookListDetailReturnsDetailSnapshot() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListTools tools = new ReaderSavedBookListTools(USER_ID, 2, ctx(service, null, null));
        List<String[]> events = new ArrayList<>();
        tools.setEventEmitter((name, phase, detail, data) -> {
            events.add(new String[]{name, phase, detail, data});
            return "end".equals(phase) ? "c2" : null;
        });

        Map<String, Object> result = tools.getMyBookListDetail(LIST_ID, null);

        assertThat(result).containsEntry("listId", LIST_ID).containsEntry("title", "科幻入门");
        assertThat((String) result.get("nextStep")).contains("applyBorrow").contains("updateBookListInfo");
        assertThat(events.get(1)[3]).contains("\"type\":\"booklist_saved\"")
                .contains("\"readingState\":\"未开始\"")
                .contains("\"isbn\":\"9781\"")
                .contains("\"readingStateCode\":\"READING\"");
    }

    @Test
    @DisplayName("按标题定位：同名书单返回候选不读取详情")
    void detailByTitleAmbiguousReturnsCandidates() {
        BookListService service = mock(BookListService.class);
        when(service.listMine(USER_ID, null)).thenReturn(List.of(summary(10L, "同名书单"), summary(11L, "同名书单")));
        ReaderSavedBookListTools tools = new ReaderSavedBookListTools(USER_ID, 2, ctx(service, null, null));

        Map<String, Object> result = tools.getMyBookListDetail(null, "《同名书单》");

        assertThat(result).containsEntry("ambiguous", true).containsEntry("success", false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) result.get("candidates");
        assertThat(candidates).extracting(c -> c.get("listId")).containsExactly(10L, 11L);
        verify(service, never()).detail(anyLong(), anyLong());
    }

    @Test
    @DisplayName("按标题定位：唯一命中则解析 listId 并读取详情")
    void detailByTitleUniqueResolves() {
        BookListService service = mock(BookListService.class);
        when(service.listMine(USER_ID, null)).thenReturn(List.of(summary(LIST_ID, "科幻入门")));
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListTools tools = new ReaderSavedBookListTools(USER_ID, 2, ctx(service, null, null));

        Map<String, Object> result = tools.getMyBookListDetail(null, "《科幻入门》");

        assertThat(result).containsEntry("listId", LIST_ID).containsEntry("title", "科幻入门");
    }

    @Test
    @DisplayName("书单不存在/非本人：透传 Service 的 404，不泄露存在性")
    void detailNonOwnerThrows404() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, 99L)).thenThrow(new BusinessException(404, "书单不存在或无权访问"));
        ReaderSavedBookListTools tools = new ReaderSavedBookListTools(USER_ID, 2, ctx(service, null, null));

        assertThatThrownBy(() -> tools.getMyBookListDetail(99L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    @DisplayName("修改书单信息：授权卡只带用户传入的字段，参数经过规范化")
    void updateBookListInfoCollectsGateOnlyProvidedFields() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        List<Map<String, Object>> argsList = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            argsList.add(args);
            rowsList.add(rows);
            return "c1";
        });

        tools.updateBookListInfo(LIST_ID, null, "  新标题 ", null, null);

        assertThat(names).containsExactly("updateBookListInfo");
        assertThat(argsList.get(0)).containsEntry("listId", LIST_ID)
                .containsEntry("title", "新标题")
                .containsEntry("description", null)
                .containsEntry("guide", null);
        assertThat(flatRows(rowsList.get(0))).contains("书单=《科幻入门》", "标题=科幻入门 → 新标题");
    }

    @Test
    @DisplayName("修改书单信息：同名书单返回候选，不发起授权卡")
    void updateBookListInfoAmbiguousTitleDoesNotGate() {
        BookListService service = mock(BookListService.class);
        when(service.listMine(USER_ID, null)).thenReturn(List.of(summary(10L, "同名"), summary(11L, "同名")));
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            return null;
        });

        Map<String, Object> result = tools.updateBookListInfo(null, "同名", "新标题", null, null);

        assertThat(result).containsEntry("ambiguous", true);
        assertThat(names).isEmpty();
    }

    @Test
    @DisplayName("修改书单信息确认执行：调用编辑服务并返回新标题")
    void updateBookListInfoConfirmedUpdates() {
        BookListManageService manage = mock(BookListManageService.class);
        BookListDetailVo updated = detail();
        updated.setTitle("新标题");
        when(manage.updatePartial(USER_ID, LIST_ID, "新标题", null, null)).thenReturn(updated);
        ReaderSavedBookListEditTools tools =
                new ReaderSavedBookListEditTools(USER_ID, 2, ctx(null, manage, null));

        Map<String, Object> result = tools.updateBookListInfoConfirmed(LIST_ID, "新标题", null, null);

        assertThat(result).containsEntry("success", true).containsEntry("title", "新标题");
        assertThat((String) result.get("message")).contains("书单信息已更新");
    }

    @Test
    @DisplayName("添加书目：已在书单中的书全部跳过时不发授权卡；新书进入授权卡并带阶段与理由")
    void addBookListItemsSkipsExistingAndCollectsNew() {
        BookListService service = mock(BookListService.class);
        BookMapper bookMapper = mock(BookMapper.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        when(bookMapper.selectById(3L)).thenReturn(book(3L, "活着", EnabledStatus.ENABLED));
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, bookMapper));
        List<String> names = new ArrayList<>();
        List<Map<String, Object>> argsList = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            argsList.add(args);
            rowsList.add(rows);
            return "c1";
        });

        // 1 已在书单中：不查库不发卡
        Map<String, Object> skipped = tools.addBookListItems(LIST_ID, null, "1", null, null);
        assertThat(skipped).containsEntry("addedCount", 0);
        assertThat(names).isEmpty();
        verify(bookMapper, never()).selectById(1L);

        // 3 为新书：应进入授权卡，重复与已存在的跳过
        tools.addBookListItems(LIST_ID, null, "3,3,1", STAGE_2, " 新书理由 ");
        assertThat(names).containsExactly("addBookListItems");
        assertThat(argsList.get(0)).containsEntry("listId", LIST_ID)
                .containsEntry("bookIds", "3")
                .containsEntry("stageId", STAGE_2)
                .containsEntry("reason", "新书理由");
        assertThat(flatRows(rowsList.get(0))).contains("新增书目（1 本）=《活着》", "已在书单跳过=1 本", "推荐理由=新书理由");
    }

    @Test
    @DisplayName("添加书目：非法 ID、批量超限、下架/不存在图书均在发卡前被拒绝")
    void addBookListItemsRejectsInvalidBeforeGate() {
        BookListService service = mock(BookListService.class);
        BookMapper bookMapper = mock(BookMapper.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        when(bookMapper.selectById(3L)).thenReturn(book(3L, "下架书", 0));
        when(bookMapper.selectById(4L)).thenReturn(null);
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, bookMapper));
        List<String> names = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            return null;
        });

        assertThatThrownBy(() -> tools.addBookListItems(LIST_ID, null, "abc", null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不正确");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            if (i > 0) {
                many.append(',');
            }
            many.append(100 + i);
        }
        assertThatThrownBy(() -> tools.addBookListItems(LIST_ID, null, many.toString(), null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("最多添加");
        assertThatThrownBy(() -> tools.addBookListItems(LIST_ID, null, "3", null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已下架");
        assertThatThrownBy(() -> tools.addBookListItems(LIST_ID, null, "4", null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不存在");
        assertThat(names).isEmpty();
    }

    @Test
    @DisplayName("添加书目确认执行：调用 Service.addItems 并回传新增/跳过/已读计数")
    void addBookListItemsConfirmedCallsService() {
        BookListService service = mock(BookListService.class);
        BookListAddResultVo vo = new BookListAddResultVo();
        vo.setAddedCount(1);
        vo.setSkippedBookIds(List.of(1L));
        vo.setAlreadyReadBookIds(List.of());
        when(service.addItems(org.mockito.ArgumentMatchers.eq(USER_ID),
                org.mockito.ArgumentMatchers.eq(LIST_ID), any())).thenReturn(vo);
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, null));

        Map<String, Object> result = tools.addBookListItemsConfirmed(LIST_ID, "2", STAGE_2, "理由");

        ArgumentCaptor<BookListAddItemsRequest> captor = ArgumentCaptor.forClass(BookListAddItemsRequest.class);
        verify(service).addItems(org.mockito.ArgumentMatchers.eq(USER_ID),
                org.mockito.ArgumentMatchers.eq(LIST_ID), captor.capture());
        assertThat(captor.getValue().getBookIds()).containsExactly(2L);
        assertThat(captor.getValue().getStageId()).isEqualTo(STAGE_2);
        assertThat(captor.getValue().getReason()).isEqualTo("理由");
        assertThat(result).containsEntry("success", true).containsEntry("addedCount", 1);
        assertThat((String) result.get("message")).contains("添加 1 本").contains("跳过 1 本");
    }

    @Test
    @DisplayName("调整书目：书名模糊命中多本返回候选，不发起授权卡")
    void updateBookListItemAmbiguousReturnsCandidates() {
        BookListService service = mock(BookListService.class);
        BookListDetailVo detail = detail();
        detail.getStages().get(0).getItems().get(0).setTitle("三体（上）");
        detail.getStages().get(0).getItems().add(itemVo(102L, 3L, "三体（下）", "9783", 1,
                BookListReadingState.NOT_STARTED));
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail);
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            return null;
        });

        Map<String, Object> result = tools.updateBookListItem(
                LIST_ID, null, null, "三体", "新理由", null, null);

        assertThat(result).containsEntry("ambiguous", true);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) result.get("candidates");
        assertThat(candidates).extracting(c -> c.get("itemId")).containsExactly(100L, 102L, 101L);
        assertThat(names).isEmpty();
    }

    @Test
    @DisplayName("调整书目：位置越界发卡前拒绝；合法移动/改理由进入授权卡")
    void updateBookListItemBoundsAndGate() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        List<Map<String, Object>> argsList = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            argsList.add(args);
            rowsList.add(rows);
            return "c1";
        });

        assertThatThrownBy(() -> tools.updateBookListItem(
                LIST_ID, null, 100L, null, null, STAGE_2, 3))
                .isInstanceOf(BusinessException.class).hasMessageContaining("超出范围");
        assertThat(names).isEmpty();

        tools.updateBookListItem(LIST_ID, null, 100L, null, "新理由", STAGE_2, 1);
        assertThat(names).containsExactly("updateBookListItem");
        assertThat(argsList.get(0)).containsEntry("listId", LIST_ID)
                .containsEntry("itemId", 100L)
                .containsEntry("reason", "新理由")
                .containsEntry("targetStageId", STAGE_2)
                .containsEntry("position", 1);
        assertThat(flatRows(rowsList.get(0))).contains("书目=《三体》");
        assertThat(flatRows(rowsList.get(0)).stream().anyMatch(r -> r.startsWith("调整位置=") && r.contains("阶段二 第 1 位")))
                .isTrue();
    }

    @Test
    @DisplayName("移除书目：按书单内书名定位并进入授权卡；确认执行重新校验后调用移除")
    void removeBookListItemResolvesAndConfirms() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        List<Map<String, Object>> argsList = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            argsList.add(args);
            return "c1";
        });

        tools.removeBookListItem(LIST_ID, null, null, "三体");
        assertThat(names).containsExactly("removeBookListItem");
        assertThat(argsList.get(0)).containsEntry("listId", LIST_ID).containsEntry("itemId", 100L);

        Map<String, Object> result = tools.removeBookListItemConfirmed(LIST_ID, 100L);
        verify(service).removeItem(USER_ID, LIST_ID, 100L);
        assertThat(result).containsEntry("success", true).containsEntry("bookTitle", "三体");
        assertThat((String) result.get("message")).contains("已将《三体》从书单《科幻入门》移除");
    }

    @Test
    @DisplayName("删除书单：授权卡提示不可恢复；确认执行先读取标题再删除")
    void deleteBookListGateAndConfirm() {
        BookListService service = mock(BookListService.class);
        when(service.detail(USER_ID, LIST_ID)).thenReturn(detail());
        ReaderSavedBookListEditTools tools = new ReaderSavedBookListEditTools(
                USER_ID, 2, ctx(service, null, null));
        List<String> names = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        List<Map<String, Object>> argsList = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((name, title, rows, args) -> {
            names.add(name);
            rowsList.add(rows);
            argsList.add(args);
            return "c1";
        });

        tools.deleteBookList(LIST_ID, null);
        assertThat(names).containsExactly("deleteBookList");
        assertThat(argsList.get(0)).containsEntry("listId", LIST_ID);
        assertThat(flatRows(rowsList.get(0))).contains("书单=《科幻入门》", "书目数量=2 本");
        assertThat(flatRows(rowsList.get(0)).stream().anyMatch(r -> r.contains("不可恢复"))).isTrue();

        Map<String, Object> result = tools.deleteBookListConfirmed(LIST_ID);
        verify(service).delete(USER_ID, LIST_ID);
        assertThat(result).containsEntry("success", true).containsEntry("deletedTitle", "科幻入门");
        assertThat((String) result.get("message")).contains("共 2 本").contains("已删除");
    }

    @Test
    @DisplayName("修改阶段确认执行：调用编辑服务并返回更新后的阶段名")
    void updateBookListStageConfirmedReturnsStageName() {
        BookListManageService manage = mock(BookListManageService.class);
        BookListDetailVo updated = detail();
        updated.getStages().get(0).setName("新阶段");
        when(manage.updateStage(USER_ID, LIST_ID, STAGE_1, "新阶段", null)).thenReturn(updated);
        ReaderSavedBookListEditTools tools =
                new ReaderSavedBookListEditTools(USER_ID, 2, ctx(null, manage, null));

        Map<String, Object> result = tools.updateBookListStageConfirmed(LIST_ID, STAGE_1, "新阶段", null);

        assertThat(result).containsEntry("success", true).containsEntry("stageName", "新阶段");
        assertThat((String) result.get("message")).contains("阶段「新阶段」已更新");
    }
}
