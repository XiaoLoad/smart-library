package com.library.booklist.service;

import com.library.borrow.entity.Borrow;
import com.library.common.BorrowStatus;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 书单阅读进度计算（纯函数，无状态，便于单测）。
 * <p>
 * 口径：
 * <ul>
 *   <li>完成 = 历史上至少有一条「已归还」记录；即使之后重新借阅，完成标记也不回退；</li>
 *   <li>展示状态优先反映当前活跃借阅：待取书 / 在读（逾期标记单独给出）；</li>
 *   <li>已取消记录忽略；待确认归还仍算「在读」，不算完成；</li>
 *   <li>书单创建前已归还的历史借阅同样计入完成。</li>
 * </ul>
 */
public final class ReadingProgressCalculator {

    /** 单个书目的阅读进度快照 */
    public record BookProgress(BookListReadingState state, boolean completed, boolean overdue,
                               String borrowNo, LocalDateTime dueTime, LocalDateTime pickupDeadline) {
    }

    /**
     * 计算书单中每个书目的阅读状态。
     *
     * @param bookIds 书单涉及的全部图书 ID
     * @param borrows 当前读者的全部借阅记录
     * @param now     当前时间（显式传入便于测试）
     */
    public Map<Long, BookProgress> calculate(Collection<Long> bookIds, List<Borrow> borrows, LocalDateTime now) {
        if (bookIds == null || bookIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> wanted = new LinkedHashSet<>(bookIds);
        Map<Long, Borrow> activeByBook = new HashMap<>();
        Set<Long> returnedBooks = new HashSet<>();
        if (borrows != null) {
            for (Borrow b : borrows) {
                if (b == null || b.getBookId() == null || !wanted.contains(b.getBookId()) || b.getStatus() == null) {
                    continue;
                }
                if (b.getStatus() == BorrowStatus.RETURNED) {
                    returnedBooks.add(b.getBookId());
                } else if (BorrowStatus.isActive(b.getStatus())) {
                    activeByBook.merge(b.getBookId(), b, ReadingProgressCalculator::laterActive);
                }
            }
        }
        Map<Long, BookProgress> result = new LinkedHashMap<>();
        for (Long bookId : wanted) {
            Borrow active = activeByBook.get(bookId);
            boolean completed = returnedBooks.contains(bookId);
            BookListReadingState state;
            boolean overdue = false;
            if (active != null) {
                if (active.getStatus() == BorrowStatus.PENDING_PICKUP) {
                    state = BookListReadingState.PENDING_PICKUP;
                } else {
                    state = BookListReadingState.READING;
                    overdue = isOverdue(active, now);
                }
            } else if (completed) {
                state = BookListReadingState.COMPLETED;
            } else {
                state = BookListReadingState.NOT_STARTED;
            }
            result.put(bookId, new BookProgress(state, completed, overdue,
                    active == null ? null : active.getBorrowNo(),
                    active == null ? null : active.getDueTime(),
                    active == null ? null : active.getPickupDeadline()));
        }
        return result;
    }

    /** 同一本书若存在多条活跃记录（正常由唯一键避免），取 ID 更大（更新）的一条 */
    private static Borrow laterActive(Borrow a, Borrow b) {
        if (a.getId() == null) {
            return b;
        }
        if (b.getId() == null) {
            return a;
        }
        return b.getId() >= a.getId() ? b : a;
    }

    /** 逾期判定：已逾期状态；借阅中超过应还时间；逾期后申请归还未确认 */
    private static boolean isOverdue(Borrow active, LocalDateTime now) {
        int status = active.getStatus();
        LocalDateTime due = active.getDueTime();
        if (status == BorrowStatus.OVERDUE) {
            return true;
        }
        if (due == null || now == null) {
            return false;
        }
        if (status == BorrowStatus.BORROWING) {
            return due.isBefore(now);
        }
        if (status == BorrowStatus.PENDING_RETURN_CONFIRM) {
            LocalDateTime request = active.getReturnRequestTime();
            return due.isBefore(now) && (request == null || request.isAfter(due));
        }
        return false;
    }
}
