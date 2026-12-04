package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 通知重发结果。
 */
@Data
@Schema(description = "通知重发结果")
public class ResendResultVo {
    @Schema(description = "重发结果说明")
    private String message;
}
