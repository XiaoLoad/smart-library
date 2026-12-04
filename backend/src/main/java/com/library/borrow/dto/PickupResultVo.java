package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 批量办理结果（逐条含 action：pickup 取书 / return 归还 / confirm 归还确认）
 */
@Data
@AllArgsConstructor
@Schema(description = "批量办理结果（管理员柜台事务）")
public class PickupResultVo {
    @Schema(description = "逐条结果明细：每项含借阅码/书名/操作人、success 标记、"
            + "action（pickup 取书 / return 归还 / confirm 归还确认）、失败时的 message")
    private List<Map<String, Object>> results;
    @Schema(description = "成功条数", example = "3")
    private int successCount;
    @Schema(description = "失败条数", example = "1")
    private int failCount;
}
