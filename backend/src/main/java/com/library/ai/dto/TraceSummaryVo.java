package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Agent 运行轨迹汇总统计。
 */
@Data
@Schema(description = "Agent 运行轨迹汇总统计")
public class TraceSummaryVo {
    @Schema(description = "总运行轮次")
    private Long totalRuns;
    @Schema(description = "工具调用总次数")
    private Long totalTools;
    @Schema(description = "工具循环总轮次")
    private Long totalRounds;
    @Schema(description = "写操作门禁触发次数")
    private Long gateCount;
    @Schema(description = "循环超限降级次数")
    private Long degradedCount;
    @Schema(description = "提示词 token 合计")
    private Long promptTokens;
    @Schema(description = "生成内容 token 合计")
    private Long completionTokens;
    @Schema(description = "平均耗时（毫秒）")
    private BigDecimal avgDurationMs;
}
