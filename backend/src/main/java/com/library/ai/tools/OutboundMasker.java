package com.library.ai.tools;

import com.library.common.AiLimits;

/**
 * 工具返回里发给模型的个人编号掩码（出站数据最小化）。
 * <p>
 * 对话内容会原样发到所配的模型渠道，管理员查读者时不必把完整的学号、工号、
 * 登录账号带出去：默认只保留末尾几位，其余打成星号。完整编号在读者管理页可查，
 * 不影响管理员业务；读者查本人数据的工具不经这里。
 */
public final class OutboundMasker {

    private OutboundMasker() {
    }

    /**
     * 保留末尾若干位明文（位数见 {@link AiLimits#OUTBOUND_MASK_VISIBLE_TAIL}），其余每位替换为星号。
     * 空值原样返回。长度不超过保留位数时整体打码——编号短时若照常保留末几位，
     * 等于原样放行。
     */
    public static String maskTail(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String value = raw.trim();
        int visible = AiLimits.OUTBOUND_MASK_VISIBLE_TAIL;
        if (value.length() <= visible) {
            return "*".repeat(value.length());
        }
        return "*".repeat(value.length() - visible) + value.substring(value.length() - visible);
    }
}
