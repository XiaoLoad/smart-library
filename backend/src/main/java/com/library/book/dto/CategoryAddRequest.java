package com.library.book.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CategoryAddRequest {
    @NotBlank(message = "分类名称不能为空")
    private String categoryName;
    @NotBlank(message = "分类编码不能为空")
    private String categoryCode;
    private Long parentId;
    private Integer sortOrder;
}
