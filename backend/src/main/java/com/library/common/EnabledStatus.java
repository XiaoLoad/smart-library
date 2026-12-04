package com.library.common;

/**
 * 通用启用/禁用状态常量。
 * <p>
 * 适用于 users.status（1 正常 / 0 禁用）、books.status（1 在架 / 0 下架）、
 * categories.status（1 启用 / 0 禁用）、announcements.status（1 发布 / 0 下线）。
 */
public final class EnabledStatus {

    /** 启用（用户正常 / 图书在架 / 分类启用 / 公告发布中） */
    public static final int ENABLED = 1;
    /** 禁用（用户禁用 / 图书下架 / 分类禁用 / 公告下线） */
    public static final int DISABLED = 0;

    private EnabledStatus() {
    }
}
