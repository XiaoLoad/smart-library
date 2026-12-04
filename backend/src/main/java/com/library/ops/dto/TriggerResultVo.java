package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 手动触发催还扫描的结果。
 */
@Data
@Schema(description = "手动触发催还扫描的结果")
public class TriggerResultVo {
    @Schema(description = "本次分发的通知条数")
    private int dispatched;
}
