package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import com.library.ai.chat.AiService;

/**
 * AI 可调整 Prompt 段（人设/语气/称呼）保存请求。
 * <p>
 * 核心业务规则硬编码在 AiService 中，不受此内容影响。
 */
@Data
@Schema(description = "AI 人设（可调整 Prompt 段）保存请求（管理员）")
public class AiPromptRequest {

    @Schema(description = "Prompt 内容（写入外部文件并即时生效；核心业务规则不受影响）")
    @NotBlank(message = "人设内容不能为空")
    private String content;
}
