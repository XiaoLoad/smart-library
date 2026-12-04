package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * AI 人设（可调整 Prompt 段）内容。
 */
@Data
@Schema(description = "AI 人设内容")
public class AiPromptVo {
    @Schema(description = "可调整的 Prompt 段（人设/语气/称呼），核心业务规则不在此处")
    private String content;
}
