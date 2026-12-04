package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 语音转文字结果。
 */
@Data
@Schema(description = "语音转文字结果")
public class AsrTranscribeVo {
    @Schema(description = "转写文本（失败时为空字符串）")
    private String text;
    @Schema(description = "音频时长（毫秒，无法解析时为 -1）")
    private Integer durationMs;
}
