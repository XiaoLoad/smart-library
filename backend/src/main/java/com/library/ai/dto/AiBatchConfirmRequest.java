package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * 批量授权确认请求（M7，batch 档位）。
 * <p>
 * 客户端只回传批次令牌与会话 ID；全部工具参数取自服务端保存的批次副本，
 * 与单笔授权一致，不存在参数被篡改的面。
 */
@Schema(description = "AI 批量授权确认请求（batch 档位授权卡回调）")
public class AiBatchConfirmRequest {

    @Schema(description = "批次令牌（服务端签发，一次性）")
    @NotBlank(message = "缺少授权令牌")
    private String token;

    @Schema(description = "当前会话 ID（与批次登记时的会话比对，防跨会话重放）")
    private Long conversationId;

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }
}
