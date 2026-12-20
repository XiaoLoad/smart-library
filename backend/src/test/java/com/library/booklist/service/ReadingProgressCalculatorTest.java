package com.library.booklist.service;

import com.library.borrow.entity.Borrow;
import com.library.common.BorrowStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 书单阅读进度计算单测：借阅状态 → 展示状态 / 完成标记 / 逾期标记。
 */
class ReadingProgressCalculatorTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 17, 12, 0);
    private static final long BOOK_A = 1L;
    private static final long BOOK_B = 2L;
    private static final long BOOK_C = 3L;

    private final ReadingProgressCalculator calculator = new ReadingProgressCalculator();

    private Borrow borrow(long id, long bookId, int status) {
        Borrow b = new Borrow();
        b.setId(id);
        b.setBookId(bookId);
        b.setStatus(status);
        return b;
    }

    @Test
    @DisplayName("历史已归还：算已读完，且不需要活跃借阅")
    void returnedCountsAsCompleted() {
        Map<Long, ReadingProgressCalculator.BookProgress> r =
                calculator.calculate(List.of(BOOK_A), List.of(borrow(1L, BOOK_A, BorrowStatus.RETURNED)), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.COMPLETED);
        assertThat(r.get(BOOK_A).completed()).isTrue();
        assertThat(r.get(BOOK_A).overdue()).isFalse();
    }

    @Test
    @DisplayName("借阅中：展示在读；超过应还时间标记逾期")
    void borrowingIsReadingAndOverdueWhenDuePassed() {
        Borrow active = borrow(1L, BOOK_A, BorrowStatus.BORROWING);
        active.setDueTime(NOW.minusDays(1));
        active.setBorrowNo("BR001");

        Map<Long, ReadingProgressCalculator.BookProgress> r = calculator.calculate(List.of(BOOK_A), List.of(active), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.READING);
        assertThat(r.get(BOOK_A).completed()).isFalse();
        assertThat(r.get(BOOK_A).overdue()).isTrue();
        assertThat(r.get(BOOK_A).borrowNo()).isEqualTo("BR001");
    }

    @Test
    @DisplayName("待取书：展示待取书，不算在读也不算完成")
    void pendingPickupIsNotReading() {
        Borrow pending = borrow(1L, BOOK_A, BorrowStatus.PENDING_PICKUP);
        pending.setPickupDeadline(NOW.plusDays(2));

        Map<Long, ReadingProgressCalculator.BookProgress> r = calculator.calculate(List.of(BOOK_A), List.of(pending), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.PENDING_PICKUP);
        assertThat(r.get(BOOK_A).completed()).isFalse();
        assertThat(r.get(BOOK_A).pickupDeadline()).isEqualTo(NOW.plusDays(2));
    }

    @Test
    @DisplayName("待确认归还：仍算在读，不算完成")
    void pendingReturnConfirmIsReadingNotCompleted() {
        Borrow pending = borrow(1L, BOOK_A, BorrowStatus.PENDING_RETURN_CONFIRM);
        pending.setDueTime(NOW.plusDays(5));

        Map<Long, ReadingProgressCalculator.BookProgress> r = calculator.calculate(List.of(BOOK_A), List.of(pending), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.READING);
        assertThat(r.get(BOOK_A).completed()).isFalse();
        assertThat(r.get(BOOK_A).overdue()).isFalse();
    }

    @Test
    @DisplayName("已逾期状态：直接标记逾期")
    void overdueStatusIsOverdue() {
        Borrow overdue = borrow(1L, BOOK_A, BorrowStatus.OVERDUE);

        Map<Long, ReadingProgressCalculator.BookProgress> r = calculator.calculate(List.of(BOOK_A), List.of(overdue), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.READING);
        assertThat(r.get(BOOK_A).overdue()).isTrue();
    }

    @Test
    @DisplayName("只有已取消记录：视为未开始")
    void cancelledOnlyIsNotStarted() {
        Map<Long, ReadingProgressCalculator.BookProgress> r =
                calculator.calculate(List.of(BOOK_A), List.of(borrow(1L, BOOK_A, BorrowStatus.CANCELLED)), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.NOT_STARTED);
        assertThat(r.get(BOOK_A).completed()).isFalse();
    }

    @Test
    @DisplayName("曾归还后重新借阅：展示在读，但完成标记保留不回退")
    void reborrowKeepsCompletedFlag() {
        Borrow returned = borrow(1L, BOOK_A, BorrowStatus.RETURNED);
        Borrow active = borrow(2L, BOOK_A, BorrowStatus.BORROWING);
        active.setDueTime(NOW.plusDays(10));

        Map<Long, ReadingProgressCalculator.BookProgress> r =
                calculator.calculate(List.of(BOOK_A), List.of(returned, active), NOW);

        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.READING);
        assertThat(r.get(BOOK_A).completed()).isTrue();
    }

    @Test
    @DisplayName("多本书混合状态与空输入")
    void mixedStatesAndEmptyInput() {
        Borrow returned = borrow(1L, BOOK_A, BorrowStatus.RETURNED);
        Borrow pending = borrow(2L, BOOK_B, BorrowStatus.PENDING_PICKUP);
        Map<Long, ReadingProgressCalculator.BookProgress> r =
                calculator.calculate(List.of(BOOK_A, BOOK_B, BOOK_C), List.of(returned, pending), NOW);

        assertThat(r).hasSize(3);
        assertThat(r.get(BOOK_A).state()).isEqualTo(BookListReadingState.COMPLETED);
        assertThat(r.get(BOOK_B).state()).isEqualTo(BookListReadingState.PENDING_PICKUP);
        assertThat(r.get(BOOK_C).state()).isEqualTo(BookListReadingState.NOT_STARTED);
        assertThat(calculator.calculate(List.of(), List.of(), NOW)).isEmpty();
    }
}
