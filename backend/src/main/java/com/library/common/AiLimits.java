package com.library.common;

/**
 * AI 对话域的限额与参数上限（工具出站掩码、续跑状态等，后端各处共用，避免散落魔数）。
 * <p>
 * 本类只有常量，与 {@link BookListLimits} 同样的处理：整文件豁免魔数检查。
 */
public final class AiLimits {

    /** 工具返回里个人编号（学号、工号、登录账号）掩码保留的末尾明文位数 */
    public static final int OUTBOUND_MASK_VISIBLE_TAIL = 4;

    private AiLimits() {
    }
}
