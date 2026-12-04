package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 图书上下架请求
 */
@Data
@Schema(description = "图书上下架请求（管理员）")
public class BookStatusRequest {

    @Schema(description = "图书 ID")
    @NotNull(message = "图书 ID 不能为空")
    private Long id;

    @Schema(description = "目标状态：1 上架 / 0 下架（仍有图书在读者手上时下架被拒绝）", example = "1")
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态参数不合法")
    @Max(value = 1, message = "状态参数不合法")
    private Integer status;
}
