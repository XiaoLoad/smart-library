package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 演示数据生成请求（仅超级管理）。
 * <p>
 * 一次可生成多条借阅记录，每条的目标状态由 scenarios 描述；逾期天数、
 * 借出天数等不传时用各自默认值。仅限目标用户是读者（教师/学生）。
 */
@Data
@Schema(description = "演示数据生成请求（仅超级管理）")
public class DemoSeedRequest {

    @Schema(description = "目标读者用户 ID（教师/学生）", example = "4")
    @NotNull(message = "目标读者不能为空")
    private Long userId;

    @Schema(description = "图书 ID 列表：逐本按 scenarios 顺序生成记录；数量少于 scenarios 时循环复用", example = "[1, 2]")
    @NotNull(message = "图书列表不能为空")
    @Size(max = 50, message = "单次最多选择 50 本图书")
    private List<Long> bookIds;

    @Schema(description = "生成场景列表，逐条与图书对应：BORROWING 借阅中 / OVERDUE 已逾期 / RETURNED_OVERDUE 逾期已归还（含罚款）",
            example = "[\"OVERDUE\"]")
    @NotNull(message = "生成场景不能为空")
    @Size(max = 20, message = "单次最多生成 20 条记录")
    private List<String> scenarios;

    @Schema(description = "逾期天数（OVERDUE / RETURNED_OVERDUE 场景的应还时间往回推的天数）", example = "5")
    @Min(value = 1, message = "逾期天数至少为 1")
    @Max(value = 365, message = "逾期天数不能超过 365")
    private Integer overdueDays;

    @Schema(description = "借出天数（BORROWING 场景的借出时间往回推的天数，应还时间在未来）", example = "10")
    @Min(value = 1, message = "借出天数至少为 1")
    @Max(value = 365, message = "借出天数不能超过 365")
    private Integer borrowedDays;
}
