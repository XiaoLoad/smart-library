package com.library.book.entity;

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
public class Book {
    /** 主键 */
    private Long id;
    /** 书名 */
    private String title;
    /** 作者 */
    private String author;
    /** 出版社 */
    private String publisher;
    /** ISBN（唯一，新增/编辑时查重） */
    private String isbn;
    /** 分类 ID（挂到分类树上） */
    private Long categoryId;
    /** 馆藏位置（索书号/架位） */
    private String location;
    /** 定价（元） */
    private BigDecimal price;
    /** 出版日期 */
    private LocalDate publishDate;
    /** 封面图 URL */
    private String coverUrl;
    /** 内容简介 */
    private String description;
    /** 馆藏总册数 */
    private Integer totalCount;
    /** 可借册数（借出扣减、归还恢复，随 totalCount 差值同步并夹取到 [0, totalCount]） */
    private Integer availableCount;
    /** 上架状态：1 在架（读者可见可借） / 0 下架（仅管理端可见） */
    private Integer status;
    /** 入库时间 */
    private LocalDateTime createTime;
}
