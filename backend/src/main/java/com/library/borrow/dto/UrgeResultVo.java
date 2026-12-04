package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 催还结果（逐条含 success / message；skipped 为非逾期等被跳过的记录数）
 */
@Data
@AllArgsConstructor
@Schema(description = "催还下发结果（管理员）")
public class UrgeResultVo {
    @Schema(description = "逐条结果明细：每项含 borrowNo、success 标记与 message（如「仅逾期记录可催还」）")
    private List<Map<String, Object>> results;
    @Schema(description = "成功下发条数", example = "2")
    private int success;
    @Schema(description = "被跳过条数（非逾期状态等）", example = "1")
    private int skipped;
}
