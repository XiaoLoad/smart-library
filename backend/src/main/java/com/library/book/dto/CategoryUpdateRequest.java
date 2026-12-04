package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 分类编辑请求
 */
@Data
@Schema(description = "编辑分类请求（管理员）")
public class CategoryUpdateRequest {
    @Schema(description = "分类 ID")
    @NotNull(message = "ID不能为空")
    private Long id;
    @Schema(description = "分类名称")
    @NotBlank(message = "分类名称不能为空")
    private String categoryName;
    @Schema(description = "排序权重（可空=不修改）")
    private Integer sortOrder;
    @Schema(description = "启用状态：1 启用 / 0 禁用（可空=不修改；级联规则见切换状态接口）")
    private Integer status;
}
