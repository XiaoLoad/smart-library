package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * AI 停止生成请求
 */
@Data
@Schema(description = "AI 停止生成请求（取消会话当前正在进行的一轮对话）")
public class AiCancelRequest {

    @Schema(description = "会话 ID")
    @NotNull(message = "会话ID不能为空")
    private Long conversationId;
}
