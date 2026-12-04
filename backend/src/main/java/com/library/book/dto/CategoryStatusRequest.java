package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 分类状态切换请求
 */
@Data
@Schema(description = "分类启用状态切换请求（管理员）")
public class CategoryStatusRequest {

    @Schema(description = "分类 ID")
    @NotNull(message = "分类 ID 不能为空")
    private Long id;

    @Schema(description = "目标状态：1 启用 / 0 禁用（禁用级联子分类；启用要求父链全部启用）", example = "1")
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态参数不合法")
    @Max(value = 1, message = "状态参数不合法")
    private Integer status;
}
