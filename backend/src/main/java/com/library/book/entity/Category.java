package com.library.book.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.util.List;

/**
 * 图书分类实体（对应 categories 表，树形结构，含子节点）。
 */
@Data
@Schema(description = "图书分类（树形节点）")
public class Category {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "父分类 ID（根节点为 0）")
    private Long parentId;
    @Schema(description = "分类名称")
    private String categoryName;
    @Schema(description = "分类编码（唯一）")
    private String categoryCode;
    @Schema(description = "树层级（根为 1）")
    private Integer level;
    @Schema(description = "排序权重")
    private Integer sortOrder;
    @Schema(description = "启用状态：1 启用 / 0 禁用（禁用会级联隐藏子树）")
    private Integer status;
    @Schema(description = "子分类（构建树时填充，递归结构）")
    private List<Category> children;

    /** 该分类（含全部子孙分类）下的图书数量，仅用于树形展示，不映射数据库列 */
    private Integer bookCount;
}
