package com.library.borrow.service;

import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import com.library.book.service.BookService;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.BorrowLimit;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.borrow.mapper.BorrowMapper;
import com.library.borrow.mapper.FineMapper;
import com.library.common.BorrowStatus;
import com.library.common.EnabledStatus;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 借阅申请的上架状态校验：下架图书不可申请借阅。
 * <p>
 * 用 Mockito 替身 Mapper，不依赖数据库。用户、额度、逾期、同书查重等前置校验一律配置为通过，
 * 只观察上架状态这一条规则与扣减失败时的表现。
 * <p>
 * 待取书取消：权限、状态前置校验，以及条件更新影响 0 行时不恢复库存。
 */
class BorrowServiceTest {

    private static final long USER_ID = 1L;
    private static final long BOOK_ID = 10L;
    private static final long BORROW_ID = 100L;
    private static final long OTHER_USER_ID = 2L;

    private BorrowService service;
    private BookMapper bookMapper;
    private BookService bookService;
    private BorrowMapper borrowMapper;

    @BeforeEach
    void setUp() {
        service = new BorrowService();
        UserMapper userMapper = mock(UserMapper.class);
        BorrowLimitMapper borrowLimitMapper = mock(BorrowLimitMapper.class);
        bookMapper = mock(BookMapper.class);
        bookService = mock(BookService.class);
        borrowMapper = mock(BorrowMapper.class);

        ReflectionTestUtils.setField(service, "userMapper", userMapper);
        ReflectionTestUtils.setField(service, "bookMapper", bookMapper);
        ReflectionTestUtils.setField(service, "borrowMapper", borrowMapper);
        ReflectionTestUtils.setField(service, "borrowLimitMapper", borrowLimitMapper);
        ReflectionTestUtils.setField(service, "fineMapper", mock(FineMapper.class));
        ReflectionTestUtils.setField(service, "transactionManager", mock(PlatformTransactionManager.class));
        ReflectionTestUtils.setField(service, "bookService", bookService);

        // 用户、额度、逾期、同书查重：全部放行
        User user = new User();
        user.setId(USER_ID);
        user.setStatus(EnabledStatus.ENABLED);
        user.setUserType(UserType.STUDENT);
        user.setRealName("测试读者");
        when(userMapper.lockById(USER_ID)).thenReturn(USER_ID);
        when(userMapper.selectById(USER_ID)).thenReturn(user);

        BorrowLimit limit = new BorrowLimit();
        limit.setMaxBooks(5);
        limit.setRenewMaxCount(1);
        limit.setPickupDays(7);
        when(borrowLimitMapper.selectByType(UserType.STUDENT)).thenReturn(limit);

        when(borrowMapper.countByUserAndStatuses(eq(USER_ID), anyList())).thenReturn(0);
        when(borrowMapper.selectOverduePending(USER_ID)).thenReturn(Collections.emptyList());
        when(borrowMapper.selectActiveByUserAndBook(USER_ID, BOOK_ID)).thenReturn(null);

        // 借阅码序列：当天序列行已存在，走 UPDATE 快路径
        when(borrowMapper.bumpSequence(anyString())).thenReturn(1);
        when(borrowMapper.lastSequence()).thenReturn(1L);
    }

    /** 登记一本指定上架状态与可借数的图书，并让 selectById 返回它 */
    private Book book(Integer status, int available) {
        Book book = new Book();
        book.setId(BOOK_ID);
        book.setTitle("围城");
        book.setStatus(status);
        book.setTotalCount(3);
        book.setAvailableCount(available);
        when(bookMapper.selectById(BOOK_ID)).thenReturn(book);
        return book;
    }

    @Test
    @DisplayName("下架图书不可申请借阅：拒绝，且不落借阅记录、不扣库存")
    void offShelfBookIsRejected() {
        book(EnabledStatus.DISABLED, 2);

        assertThatThrownBy(() -> service.apply(USER_ID, BOOK_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已下架");

        verify(borrowMapper, never()).insert(any(Borrow.class));
        verify(bookMapper, never()).decreaseAvailable(anyLong(), anyInt());
    }

    @Test
    @DisplayName("status 为空视为未上架，同样拒绝")
    void nullStatusIsTreatedAsOffShelf() {
        book(null, 2);

        assertThatThrownBy(() -> service.apply(USER_ID, BOOK_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已下架");
    }

    @Test
    @DisplayName("在架且有库存的图书可以申请：落库并扣减库存")
    void onShelfBookCanBeApplied() {
        book(EnabledStatus.ENABLED, 1);
        when(bookMapper.decreaseAvailable(BOOK_ID, 1)).thenReturn(1);

        Borrow record = service.apply(USER_ID, BOOK_ID);

        assertThat(record.getStatus()).isEqualTo(BorrowStatus.PENDING_PICKUP);
        verify(borrowMapper).insert(any(Borrow.class));
        verify(bookMapper).decreaseAvailable(BOOK_ID, 1);
    }

    @Test
    @DisplayName("扣减影响 0 行（库存被抢空或并发下架）：返回业务提示而非 500")
    void failedDecrementIsReportedAsBusinessError() {
        book(EnabledStatus.ENABLED, 1);
        when(bookMapper.decreaseAvailable(BOOK_ID, 1)).thenReturn(0);

        assertThatThrownBy(() -> service.apply(USER_ID, BOOK_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请刷新后重试");
    }

    @Test
    @DisplayName("AI 预检与申请校验同口径：下架图书返回拒绝原因而不抛异常")
    void offShelfBookFailsPreCheck() {
        book(EnabledStatus.DISABLED, 2);

        assertThat(service.checkBorrowable(USER_ID, BOOK_ID)).contains("已下架");
    }

    /** 登记一条待取书记录并让 selectById 返回它 */
    private Borrow pendingPickup(long ownerId) {
        Borrow record = new Borrow();
        record.setId(BORROW_ID);
        record.setUserId(ownerId);
        record.setBookId(BOOK_ID);
        record.setStatus(BorrowStatus.PENDING_PICKUP);
        when(borrowMapper.selectById(BORROW_ID)).thenReturn(record);
        return record;
    }

    @Test
    @DisplayName("读者取消本人的待取书记录：状态改为已取消，并恢复库存")
    void readerCanCancelOwnPendingPickup() {
        pendingPickup(USER_ID);
        when(borrowMapper.cancelPendingPickup(BORROW_ID, "读者主动取消")).thenReturn(1);
        when(bookService.restoreAvailable(BOOK_ID, 1)).thenReturn(1);

        Borrow record = service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, null);

        assertThat(record.getStatus()).isEqualTo(BorrowStatus.CANCELLED);
        assertThat(record.getRemark()).isEqualTo("读者主动取消");
        verify(bookService).restoreAvailable(BOOK_ID, 1);
    }

    @Test
    @DisplayName("读者不能取消他人的记录：403，且不改状态、不动库存")
    void readerCannotCancelOthersRecord() {
        pendingPickup(OTHER_USER_ID);

        assertThatThrownBy(() -> service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403));

        verify(borrowMapper, never()).cancelPendingPickup(anyLong(), any());
        verify(bookService, never()).restoreAvailable(anyLong(), anyInt());
    }

    @Test
    @DisplayName("非待取书状态不能取消：409，且不改状态、不动库存")
    void nonPendingPickupCannotBeCancelled() {
        Borrow record = pendingPickup(USER_ID);
        record.setStatus(BorrowStatus.BORROWING);

        assertThatThrownBy(() -> service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));

        verify(borrowMapper, never()).cancelPendingPickup(anyLong(), any());
        verify(bookService, never()).restoreAvailable(anyLong(), anyInt());
    }

    @Test
    @DisplayName("条件更新影响 0 行（已被取书或取消）：返回 409，且不恢复库存")
    void alreadyProcessedRecordIsReportedAsConflict() {
        pendingPickup(USER_ID);
        when(borrowMapper.cancelPendingPickup(BORROW_ID, "读者主动取消")).thenReturn(0);

        assertThatThrownBy(() -> service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));

        verify(bookService, never()).restoreAvailable(anyLong(), anyInt());
    }

    @Test
    @DisplayName("取消原因超过上限：400，且不改状态")
    void tooLongReasonIsRejected() {
        pendingPickup(USER_ID);

        assertThatThrownBy(() -> service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, "长".repeat(51)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(400));

        verify(borrowMapper, never()).cancelPendingPickup(anyLong(), any());
    }

    @Test
    @DisplayName("管理员可取消任意读者的记录，原因写入备注")
    void adminCanCancelAnyRecordWithReason() {
        pendingPickup(OTHER_USER_ID);
        when(borrowMapper.cancelPendingPickup(BORROW_ID, "管理员取消：读者已离校")).thenReturn(1);
        when(bookService.restoreAvailable(BOOK_ID, 1)).thenReturn(1);

        Borrow record = service.cancel(7L, UserType.ADMIN, BORROW_ID, null, "读者已离校");

        assertThat(record.getStatus()).isEqualTo(BorrowStatus.CANCELLED);
        assertThat(record.getRemark()).isEqualTo("管理员取消：读者已离校");
        verify(bookService).restoreAvailable(BOOK_ID, 1);
    }

    @Test
    @DisplayName("取消原因正好等于上限：应当通过")
    void reasonAtMaxLengthIsAccepted() {
        pendingPickup(USER_ID);
        when(borrowMapper.cancelPendingPickup(BORROW_ID, "读者主动取消：" + "长".repeat(50))).thenReturn(1);
        when(bookService.restoreAvailable(BOOK_ID, 1)).thenReturn(1);

        Borrow record = service.cancel(USER_ID, UserType.STUDENT, BORROW_ID, null, "长".repeat(50));

        assertThat(record.getStatus()).isEqualTo(BorrowStatus.CANCELLED);
        verify(bookService).restoreAvailable(BOOK_ID, 1);
    }

    @Test
    @DisplayName("不传 ID、只传借阅码：按借阅码查到记录并取消")
    void cancelByBorrowNoInsteadOfId() {
        Borrow owned = pendingPickup(USER_ID);
        when(borrowMapper.selectByBorrowNo("BR202612120001")).thenReturn(owned);
        when(borrowMapper.cancelPendingPickup(BORROW_ID, "读者主动取消")).thenReturn(1);
        when(bookService.restoreAvailable(BOOK_ID, 1)).thenReturn(1);

        Borrow record = service.cancel(USER_ID, UserType.STUDENT, null, "BR202612120001", null);

        assertThat(record.getStatus()).isEqualTo(BorrowStatus.CANCELLED);
        verify(bookService).restoreAvailable(BOOK_ID, 1);
    }
}
