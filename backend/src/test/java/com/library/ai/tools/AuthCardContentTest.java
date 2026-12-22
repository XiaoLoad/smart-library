package com.library.ai.tools;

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
                null, null, null, null, null, null, null, null, null, null, null);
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
