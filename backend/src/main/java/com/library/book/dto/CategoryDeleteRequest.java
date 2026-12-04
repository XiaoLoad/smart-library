package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 分类删除请求
 */
@Data
@Schema(description = "删除分类请求（管理员，含全部子孙分类）")
public class CategoryDeleteRequest {

    @Schema(description = "分类 ID（其下仍有图书时删除被拒绝）")
    @NotNull(message = "分类 ID 不能为空")
    private Long id;
}
