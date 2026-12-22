package com.library.common;

/**
 * 书单草稿状态常量（booklist_drafts.status 字段的权威定义）。
 * <p>
 * 0=对话草稿（可继续调整/保存）；1=已保存为正式书单（幂等返回）；2=已作废（被重新生成替代）。
 */
public final class BookListDraftStatus {

    /** 草稿：可继续调整与保存 */
    public static final int DRAFT = 0;
    /** 已保存为正式书单 */
    public static final int SAVED = 1;
    /** 已作废：被重新生成的草稿替代 */
    public static final int SUPERSEDED = 2;

    private BookListDraftStatus() {
    }
}
