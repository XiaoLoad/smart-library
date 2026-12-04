package com.library.common;

/**
 * 罚款状态常量（fines.status 字段的权威定义）。
 */
public final class FineStatus {

    /** 未缴：罚款已生成，待缴纳（统计口径中的「未缴罚款」只计此状态） */
    public static final int UNPAID = 0;
    /** 已缴：已完成缴费，paidTime 为缴费时间 */
    public static final int PAID = 1;

    private FineStatus() {
    }
}
