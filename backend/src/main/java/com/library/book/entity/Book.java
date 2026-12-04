package com.library.book.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 图书实体（对应 books 表）。
 * <p>
 * 下架（{@link #status}=0）不删数据：历史借阅关联全部保留，可随时重新上架。
 */
@Data
@Schema(description = "图书信息")
public class Book {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "书名", example = "深入理解Java虚拟机")
    private String title;
    @Schema(description = "作者")
    private String author;
    @Schema(description = "出版社")
    private String publisher;
    @Schema(description = "ISBN（全局唯一）")
    private String isbn;
    @Schema(description = "分类 ID")
    private Long categoryId;
    @Schema(description = "馆藏位置（索书号/架位）")
    private String location;
    @Schema(description = "定价（元）")
    private BigDecimal price;
    @Schema(description = "出版日期")
    private LocalDate publishDate;
    @Schema(description = "封面图 URL")
    private String coverUrl;
    @Schema(description = "内容简介")
    private String description;
    @Schema(description = "馆藏总册数")
    private Integer totalCount;
    @Schema(description = "当前可借册数（借出扣减、归还恢复）")
    private Integer availableCount;
    @Schema(description = "上架状态：1 在架（读者可见可借） / 0 下架（仅管理端可见）", example = "1")
    private Integer status;
    @Schema(description = "入库时间")
    private LocalDateTime createTime;
}
