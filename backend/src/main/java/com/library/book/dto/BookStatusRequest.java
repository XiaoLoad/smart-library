package com.library.book.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 图书上下架请求
 */
@Data
public class BookStatusRequest {

    @NotNull(message = "图书 ID 不能为空")
    private Long id;

    /**
     * 0=下架 1=上架
     */
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态参数不合法")
    @Max(value = 1, message = "状态参数不合法")
    private Integer status;
}
