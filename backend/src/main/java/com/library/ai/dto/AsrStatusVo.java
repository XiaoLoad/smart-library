package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 语音功能状态。
 */
@Data
@Schema(description = "语音功能状态")
public class AsrStatusVo {
    @Schema(description = "是否存在启用中的 ASR 渠道")
    private Boolean available;
}
