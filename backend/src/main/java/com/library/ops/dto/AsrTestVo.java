package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * ASR 渠道连通性测试结果。
 */
@Data
@Schema(description = "ASR 渠道连通性测试结果")
public class AsrTestVo {
    @Schema(description = "链路是否连通")
    private Boolean ok;
    @Schema(description = "本次测试耗时（毫秒）")
    private Long latencyMs;
    @Schema(description = "结果说明（失败时为原因）")
    private String message;
}
