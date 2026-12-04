package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import java.math.BigDecimal;

@Data
public class BookAddRequest {
    @Schema(description = "书名", example = "深入理解Java虚拟机")
    @NotBlank(message = "书名不能为空")
    private String title;
    @Schema(description = "作者", example = "周志明")
    @NotBlank(message = "作者不能为空")
    private String author;
    @Schema(description = "ISBN（全局唯一，重复新增会被拒绝）", example = "9787111644730")
    @NotBlank(message = "ISBN不能为空")
    private String isbn;
    @Schema(description = "出版社（可空，入库时补空串）", example = "机械工业出版社")
    private String publisher;
    @Schema(description = "分类 ID（该分类及其祖先链必须全部启用）")
    private Long categoryId;
    @Schema(description = "馆藏位置（索书号/架位，可空）", example = "TP311.56/12")
    private String location;
    @Schema(description = "定价（元，≥10）", example = "79.90")
    @DecimalMin(value = "10.00", message = "价格不能低于10元")
    private BigDecimal price;
    @Schema(description = "封面图 URL（可空，可通过文件上传接口获得）")
    private String coverUrl;
    @Schema(description = "内容简介（可空）")
    private String description;
    @Schema(description = "馆藏总册数（不传默认 1；初始可借数=馆藏数）", example = "3")
    private Integer totalCount;
}
