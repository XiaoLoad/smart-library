package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "新增分类请求（管理员）")
public class CategoryAddRequest {
    @Schema(description = "分类名称", example = "计算机科学")
    @NotBlank(message = "分类名称不能为空")
    private String categoryName;
    @Schema(description = "分类编码（全局唯一）", example = "CS")
    @NotBlank(message = "分类编码不能为空")
    private String categoryCode;
    @Schema(description = "父分类 ID（不传或 0 为根分类；父分类须处于启用状态）")
    private Long parentId;
    @Schema(description = "排序权重（不传默认 1）", example = "1")
    private Integer sortOrder;
}
