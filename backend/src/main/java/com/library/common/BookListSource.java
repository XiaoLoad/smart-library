package com.library.common;

/**
 * 书单来源常量（booklists.source 字段的权威定义）。
 * <p>
 * 0=读者手动创建；1=AI 生成（含 AI 预览后保存）。
 */
public final class BookListSource {

    /** 手动创建 */
    public static final int MANUAL = 0;
    /** AI 生成 */
    public static final int AI = 1;

    private BookListSource() {
    }
}
