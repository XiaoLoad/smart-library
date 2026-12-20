package com.library.booklist.service;

/**
 * 书单条目阅读状态（由借阅历史实时推导，不落库）。
 */
public enum BookListReadingState {
    /** 未开始：无借阅记录，或仅有已取消记录 */
    NOT_STARTED,
    /** 待取书：当前有 status=0 的活跃借阅 */
    PENDING_PICKUP,
    /** 在读：当前有借阅中/已逾期/待确认归还的活跃借阅 */
    READING,
    /** 已读完：历史上至少有一条已归还记录 */
    COMPLETED
}
