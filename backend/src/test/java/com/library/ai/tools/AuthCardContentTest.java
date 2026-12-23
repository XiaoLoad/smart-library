package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.entity.BookListDraft;
import com.library.booklist.service.BookListDraftService;
import com.library.common.BookListDraftStatus;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.Fine;
import com.library.borrow.mapper.BorrowMapper;
import com.library.borrow.mapper.FineMapper;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 授权卡内容与管理员罚款查询的单测：授权卡必须展示具体业务数据（书名、读者、状态等），
 * 不出现工具函数名；罚款查询要带出读者身份、学号与班级，供 GenUI 与模型回答使用。
 */
class AuthCardContentTest {

    private static AiToolContext ctx(BorrowMapper borrowMapper, FineMapper fineMapper, UserMapper userMapper) {
        return new AiToolContext(borrowMapper, null, fineMapper, null, null, userMapper,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static Borrow borrow(String borrowNo, String bookTitle, String userName, Integer status) {
        Borrow b = new Borrow();
        b.setBorrowNo(borrowNo);
        b.setBookTitle(bookTitle);
        b.setUserName(userName);
        b.setStatus(status);
        return b;
    }

    private static List<String> flatRows(List<Map<String, String>> rows) {
        return rows.stream().map(r -> r.get("key") + "=" + r.get("value")).toList();
    }

    @Test
    @DisplayName("管理员罚款查询：带出读者姓名、身份、学号与班级，按状态过滤并保留命中总数")
    void adminQueryFinesCarriesReaderInfo() {
        FineMapper fineMapper = mock(FineMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        Fine fine = new Fine();
        fine.setId(1L);
        fine.setUserId(10L);
        fine.setUserName("张三");
        fine.setBorrowNo("BR202612220001");
        fine.setBookTitle("三体·地球往事");
        fine.setAmount(new BigDecimal("3.50"));
        fine.setDaysOverdue(7);
        fine.setStatus(0);
        fine.setReason("逾期归还");
        when(fineMapper.selectList(null, true)).thenReturn(List.of(fine));
        User user = new User();
        user.setId(10L);
        user.setRealName("张三");
        user.setUserType(2);
        user.setStudentNo("2023001234");
        user.setClassName("计算机2301");
        when(userMapper.selectById(10L)).thenReturn(user);

        AdminTools tools = new AdminTools(1L, 3, ctx(null, fineMapper, userMapper));
        Map<String, Object> result = tools.adminQueryFines("0");

        assertThat(result.get("total")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) result.get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0))
                .containsEntry("userName", "张三")
                .containsEntry("role", "学生")
                .containsEntry("studentNo", "2023001234")
                .containsEntry("className", "计算机2301")
                .containsEntry("bookTitle", "三体·地球往事")
                .containsEntry("amount", "3.50")
                .containsEntry("daysOverdue", 7)
                .containsEntry("status", "未缴")
                .containsEntry("reason", "逾期归还");
        assertThat(tools.adminQueryFines("1").get("total")).isEqualTo(0);
    }

    @Test
    @DisplayName("管理员柜台办理授权卡：标题带书名，明细列出借阅码、读者、状态与办理事项，不出现函数名")
    void adminCounterCardShowsConcreteContent() {
        BorrowMapper borrowMapper = mock(BorrowMapper.class);
        when(borrowMapper.selectByBorrowNo("BR202612220001"))
                .thenReturn(borrow("BR202612220001", "三体·地球往事", "张三", 0));
        AdminTools tools = new AdminTools(1L, 3, ctx(borrowMapper, null, null));
        tools.setPermissionMode(PermissionMode.CONFIRM);
        List<String> titles = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setBatchCollector((toolName, title, rows, args) -> {
            titles.add(title);
            rowsList.add(rows);
            return "c1";
        });

        tools.adminCounterProcess("BR202612220001");

        assertThat(titles).containsExactly("柜台办理《三体·地球往事》");
        assertThat(flatRows(rowsList.get(0))).containsExactly(
                "借阅码=BR202612220001", "读者=张三", "当前状态=待取书", "办理事项=取书确认");
        assertThat(rowsList.get(0).toString()).doesNotContain("adminCounterProcess");
    }

    @Test
    @DisplayName("管理员取消待取书授权卡：标题带书名，明细含读者、状态与取消原因")
    void adminCancelPickupCardShowsConcreteContent() {
        BorrowMapper borrowMapper = mock(BorrowMapper.class);
        when(borrowMapper.selectByBorrowNo("BR202612220003"))
                .thenReturn(borrow("BR202612220003", "活着", "李四", 0));
        AdminTools tools = new AdminTools(1L, 3, ctx(borrowMapper, null, null));
        tools.setPermissionMode(PermissionMode.CONFIRM);
        List<String> titles = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setBatchCollector((toolName, title, rows, args) -> {
            titles.add(title);
            rowsList.add(rows);
            return "c1";
        });

        tools.adminCancelPickup("BR202612220003", "读者申请取消");

        assertThat(titles).containsExactly("取消取书《活着》");
        assertThat(flatRows(rowsList.get(0))).containsExactly(
                "借阅码=BR202612220003", "读者=李四", "当前状态=待取书", "取消原因=读者申请取消");
        assertThat(rowsList.get(0).toString()).doesNotContain("adminCancelPickup");
    }

    private static AiToolContext ctxWithDraft(BookListDraftService draftService) {
        return new AiToolContext(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, new ObjectMapper(), draftService, null, null);
    }

    private static BookListDraft draft(int status, String payload) {
        BookListDraft draft = new BookListDraft();
        draft.setId(88L);
        draft.setUserId(10L);
        draft.setStatus(status);
        draft.setRevision(2);
        draft.setPayload(payload);
        return draft;
    }

    private static String draftPayload() {
        return """
                {"title":"科幻入门","description":"简介","guide":"## 导读","source":1,"total":2,
                 "stages":[{"name":"阶段一","goal":"目标","items":[
                   {"bookId":1,"title":"三体","reason":"硬科幻"},
                   {"bookId":2,"title":"活着","reason":"现实题材"}
                 ]}],
                 "meta":{"strategyLabel":"主题语义召回","lastInstruction":"减少到2本"}}""";
    }

    @Test
    @DisplayName("保存书单授权卡：标题带书名，明细列出标题/书目数/生成依据/最近调整，不出现函数名")
    void saveBookListAuthCardShowsConcreteContent() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(10L, 88L)).thenReturn(draft(BookListDraftStatus.DRAFT, draftPayload()));
        ReaderBookListTools tools = new ReaderBookListTools(10L, 2, ctxWithDraft(draftService));
        tools.setPermissionMode(PermissionMode.CONFIRM);
        List<String> titles = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setBatchCollector((toolName, title, rows, args) -> {
            titles.add(title);
            rowsList.add(rows);
            return "c3";
        });

        tools.saveBookListDraft(88L, null);

        assertThat(titles).containsExactly("保存书单《科幻入门》");
        assertThat(flatRows(rowsList.get(0))).containsExactly(
                "书单标题=科幻入门", "书目数量=2 本", "生成依据=主题语义召回",
                "最近调整=减少到2本", "保存位置=我的书单");
        assertThat(rowsList.get(0).toString()).doesNotContain("saveBookListDraft");
    }

    @Test
    @DisplayName("保存书单确认执行：返回书单 ID/书目数/已读计入提示，供续跑与卡片同步")
    void saveBookListConfirmedReturnsResult() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        BookListDetailVo detail = new BookListDetailVo();
        detail.setId(55L);
        detail.setTitle("科幻入门");
        detail.setTotalCount(2);
        detail.setCompletedCount(1);
        when(draftService.saveDraft(10L, 88L, "新标题", null)).thenReturn(detail);
        ReaderBookListTools tools = new ReaderBookListTools(10L, 2, ctxWithDraft(draftService));

        Map<String, Object> result = tools.saveBookListDraftConfirmed(88L, "新标题");

        assertThat(result).containsEntry("success", true)
                .containsEntry("draftId", 88L)
                .containsEntry("listId", 55L)
                .containsEntry("title", "科幻入门")
                .containsEntry("totalCount", 2)
                .containsEntry("completedCount", 1);
        assertThat((String) result.get("message"))
                .contains("已保存到我的书单").contains("《科幻入门》").contains("1 本你已读过");
    }

    @Test
    @DisplayName("保存书单：草稿此前已保存时幂等返回，不弹授权卡")
    void saveBookListAlreadySavedSkipsAuthCard() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        BookListDraft saved = draft(BookListDraftStatus.SAVED, draftPayload());
        saved.setSavedListId(55L);
        when(draftService.findOwned(10L, 88L)).thenReturn(saved);
        BookListDetailVo detail = new BookListDetailVo();
        detail.setId(55L);
        detail.setTitle("科幻入门");
        detail.setTotalCount(2);
        detail.setCompletedCount(0);
        when(draftService.saveDraft(10L, 88L, null, null)).thenReturn(detail);
        ReaderBookListTools tools = new ReaderBookListTools(10L, 2, ctxWithDraft(draftService));
        List<String> collected = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((toolName, title, rows, args) -> {
            collected.add(toolName);
            return "c1";
        });

        Map<String, Object> result = tools.saveBookListDraft(88L, null);

        assertThat(collected).isEmpty();
        assertThat(result).containsEntry("success", true).containsEntry("alreadySaved", true)
                .containsEntry("listId", 55L);
    }

    @Test
    @DisplayName("保存空书目草稿：发起授权前直接 400 拒绝，不弹空白授权卡")
    void saveBookListEmptyDraftRejectedBeforeAuthCard() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(10L, 88L)).thenReturn(draft(BookListDraftStatus.DRAFT,
                "{\"title\":\"空书单\",\"stages\":[{\"name\":\"阶段\",\"items\":[]}]}"));
        ReaderBookListTools tools = new ReaderBookListTools(10L, 2, ctxWithDraft(draftService));
        List<String> collected = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((toolName, title, rows, args) -> {
            collected.add(toolName);
            return "c1";
        });

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tools.saveBookListDraft(88L, null))
                .isInstanceOf(com.library.common.exception.BusinessException.class)
                .hasMessageContaining("没有可保存的书目");
        assertThat(collected).isEmpty();
    }

    @Test
    @DisplayName("读者取消借阅授权卡：标题带书名，明细含借阅码、状态与取书截止")
    void readerCancelCardShowsBookAndStatus() {
        BorrowMapper borrowMapper = mock(BorrowMapper.class);
        Borrow b = borrow("BR202612220002", "三体全集典藏版", null, 0);
        b.setPickupDeadline(LocalDateTime.of(2026, 12, 24, 10, 0));
        when(borrowMapper.selectByBorrowNo("BR202612220002")).thenReturn(b);
        ReaderTools tools = new ReaderTools(10L, 2, ctx(borrowMapper, null, null));
        tools.setPermissionMode(PermissionMode.CONFIRM);
        List<String> titles = new ArrayList<>();
        List<List<Map<String, String>>> rowsList = new ArrayList<>();
        tools.setBatchCollector((toolName, title, rows, args) -> {
            titles.add(title);
            rowsList.add(rows);
            return "c1";
        });

        tools.cancelMyBorrow("BR202612220002");

        assertThat(titles).containsExactly("取消取书《三体全集典藏版》");
        assertThat(flatRows(rowsList.get(0))).containsExactly(
                "借阅码=BR202612220002", "当前状态=待取书", "取书截止=2026-12-24");
        assertThat(rowsList.get(0).toString()).doesNotContain("cancelMyBorrow");
    }
}
