package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * AI 授权续跑请求（恢复被授权卡挂起的一轮）。
 */
@Data
@Schema(description = "AI 授权续跑请求：恢复被授权卡挂起的那一轮并继续生成")
public class AiResumeRequest {

    @Schema(description = "会话 ID")
    @NotNull(message = "会话ID不能为空")
    private Long conversationId;

    @Schema(description = "要续跑的轮次标识：本轮结束的 done 事件里的 turnId，或待确认授权接口返回的 turnId")
    @NotBlank(message = "缺少轮次标识")
    private String turnId;
}
