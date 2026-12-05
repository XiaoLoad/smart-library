package com.library.borrow.service;

import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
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
 */
class BorrowServiceTest {

    private static final long USER_ID = 1L;
    private static final long BOOK_ID = 10L;

    private BorrowService service;
    private BookMapper bookMapper;
    private BorrowMapper borrowMapper;

    @BeforeEach
    void setUp() {
        service = new BorrowService();
        UserMapper userMapper = mock(UserMapper.class);
        BorrowLimitMapper borrowLimitMapper = mock(BorrowLimitMapper.class);
        bookMapper = mock(BookMapper.class);
        borrowMapper = mock(BorrowMapper.class);

        ReflectionTestUtils.setField(service, "userMapper", userMapper);
        ReflectionTestUtils.setField(service, "bookMapper", bookMapper);
        ReflectionTestUtils.setField(service, "borrowMapper", borrowMapper);
        ReflectionTestUtils.setField(service, "borrowLimitMapper", borrowLimitMapper);
        ReflectionTestUtils.setField(service, "fineMapper", mock(FineMapper.class));
        ReflectionTestUtils.setField(service, "transactionManager", mock(PlatformTransactionManager.class));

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
}
