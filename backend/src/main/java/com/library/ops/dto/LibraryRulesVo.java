package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 馆内规则（罚款费率等）。
 */
@Data
@Schema(description = "馆内规则")
public class LibraryRulesVo {
    @Schema(description = "逾期罚款费率（元/天）", example = "0.10")
    private BigDecimal fineRatePerDay;
}
