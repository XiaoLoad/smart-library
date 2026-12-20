package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * AI 确认请求
 */
@Data
@Schema(description = "AI 写操作授权确认请求（授权卡确认回调）")
public class AiConfirmRequest {

    @Schema(description = "授权令牌（服务端签发，客户端只回传它；一次性、60 秒过期）")
    @NotBlank(message = "缺少授权令牌")
    private String token;

    @Schema(description = "期望执行的工具名（与令牌签发时比对，防拿 A 工具令牌执行 B 工具）")
    @NotBlank(message = "缺少操作标识")
    private String tool;

    @Schema(description = "当前会话 ID（可选）：与令牌签发时的会话比对防跨会话重放；未传跳过该校验")
    private Long conversationId;

    @Schema(description = "是否同时勾选「本轮其余同类授权一并确认」；true 时同一轮里同工具、仍待确认的授权一并执行（仅限本轮已弹出的卡，不跨轮）")
    private Boolean applyToTurn;
}
