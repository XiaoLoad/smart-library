package com.library.common;

/**
 * AI 对话域的限额与参数上限（工具出站掩码、续跑状态等，后端各处共用，避免散落魔数）。
 * <p>
 * 本类只有常量，与 {@link BookListLimits} 同样的处理：整文件豁免魔数检查。
 */
public final class AiLimits {

    /** 工具返回里个人编号（学号、工号、登录账号）掩码保留的末尾明文位数 */
    public static final int OUTBOUND_MASK_VISIBLE_TAIL = 4;

    /** 授权续跑的链式深度上限：一条任务链最多续跑这么多次，超限返回 429 */
    public static final int MAX_RESUME_CHAIN_DEPTH = 3;

    /** 挂起的轮次状态保留时长（分钟）：授权令牌 60 秒就过期，用户处理完授权再回来远用不到这么久 */
    public static final int TURN_STATE_RETENTION_MINUTES = 30;

    /** 过期轮次状态的清理间隔（毫秒） */
    public static final long TURN_STATE_PURGE_INTERVAL_MS = 60_000L;

    /**
     * 续跑记忆的窗口大小：要装下轮前文本历史、被挂起那一轮的全部消息（含工具调用与结果）、
     * 之后的系统回执与引导语。普通轮的窗口只有 40 条，续跑时照用会把被挂起那一轮的开头挤出去。
     */
    public static final int RESUME_MEMORY_MAX_MESSAGES = 100;

    private AiLimits() {
    }
}
