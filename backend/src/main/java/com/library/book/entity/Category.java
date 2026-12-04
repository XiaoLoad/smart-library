package com.library.book.entity;

import lombok.Data;
import java.util.List;

/**
 * 图书分类实体（对应 categories 表，树形结构，含子节点）。
 */
@Data
public class Category {
    /** 主键 */
    private Long id;
    /** 父分类 ID（根节点为 0） */
    private Long parentId;
    /** 分类名称 */
    private String categoryName;
    /** 分类编码（唯一） */
    private String categoryCode;
    /** 树层级（根为 1） */
    private Integer level;
    /** 排序权重 */
    private Integer sortOrder;
    /** 启用状态：1 启用 / 0 禁用（禁用会级联隐藏子树） */
    private Integer status;
    /** 子分类（构建树时填充，不映射数据库列） */
    private List<Category> children;

    /** 该分类（含全部子孙分类）下的图书数量，仅用于树形展示，不映射数据库列 */
    private Integer bookCount;
}
