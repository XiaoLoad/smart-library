package com.library.common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 借阅状态常量（borrows.status 字段的权威定义）。
 * <p>
 * 状态流转：
 * <pre>
 * 0 待取书 ──取书──▶ 1 借阅中 ──归还申请──▶ 5 待确认归还 ──确认──▶ 2 已归还
 *    │                 │                    │
 *    │超期/主动取消       │超期                 │驳回
 *    ▼                  ▼                    ▼
 * 4 已取消          3 已逾期 ──────────────▶（驳回后回落 1/3，逾期继续计）
 * </pre>
 */
public final class BorrowStatus {

    /** 待取书：申请通过，等待读者到馆取书（超期由定时任务自动取消，读者或管理员也可主动取消，均恢复库存） */
    public static final int PENDING_PICKUP = 0;
    /** 借阅中：已取书，书在读者手上 */
    public static final int BORROWING = 1;
    /** 已归还：管理员确认归还（柜台直接归还或归还申请确认），库存已恢复 */
    public static final int RETURNED = 2;
    /** 已逾期：借阅中超过应还时间（仍是「书在手」，归还/续借等按逾期规则拦截） */
    public static final int OVERDUE = 3;
    /** 已取消：待取书被取消（超期由定时任务自动取消，或由读者/管理员主动取消），库存已恢复 */
    public static final int CANCELLED = 4;
    /** 待确认归还：读者发起归还申请，书未回库，待管理员核对确认（罚款以申请时间为基准结算） */
    public static final int PENDING_RETURN_CONFIRM = 5;

    private BorrowStatus() {
    }

    /** 状态中文文案（提示语/看板展示用） */
    public static String label(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case PENDING_PICKUP -> "待取书";
            case BORROWING -> "借阅中";
            case RETURNED -> "已归还";
            case OVERDUE -> "已逾期";
            case CANCELLED -> "已取消";
            case PENDING_RETURN_CONFIRM -> "待确认归还";
            default -> "状态" + status;
        };
    }

    /** 是否「书在读者手上」（未回库、未完结）：待取书 / 借阅中 / 已逾期 / 待确认归还 */
    public static boolean isActive(Integer status) {
        return status != null && status != RETURNED && status != CANCELLED;
    }

    /** 状态 → 中文文案映射（统一转 Map 输出场景用） */
    public static Map<Integer, String> labelMap() {
        Map<Integer, String> m = new LinkedHashMap<>();
        for (int s = 0; s <= 5; s++) {
            m.put(s, label(s));
        }
        return m;
    }
}
