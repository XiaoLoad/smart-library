package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 批量授权执行结果（逐项回报，部分失败不影响已成功项）。
 */
@Data
@Schema(description = "批量授权执行结果")
public class BatchConfirmResultVo {
    @Schema(description = "是否全部成功")
    private Boolean success;
    @Schema(description = "总项数")
    private Integer total;
    @Schema(description = "成功项数")
    private Integer successCount;
    @Schema(description = "失败项数")
    private Integer failCount;
    @Schema(description = "逐项执行结果（各工具返回结构不同，含 tool/title/success/message 等字段）")
    private List<Map<String, Object>> results;
    @Schema(description = "汇总说明文案")
    private String message;
}
