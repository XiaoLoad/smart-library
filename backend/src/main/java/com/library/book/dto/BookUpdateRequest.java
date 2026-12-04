package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import java.math.BigDecimal;

@Data
@Schema(description = "编辑图书请求（管理员，全量更新）")
public class BookUpdateRequest {
    @Schema(description = "图书 ID")
    @NotNull(message = "图书ID不能为空")
    private Long id;
    @Schema(description = "书名")
    @NotBlank(message = "书名不能为空")
    private String title;
    @Schema(description = "作者")
    @NotBlank(message = "作者不能为空")
    private String author;
    @Schema(description = "ISBN（不能与其他图书冲突）")
    @NotBlank(message = "ISBN不能为空")
    private String isbn;
    @Schema(description = "出版社（可空，入库时补空串）")
    private String publisher;
    @Schema(description = "分类 ID（该分类及其祖先链必须全部启用）")
    private Long categoryId;
    @Schema(description = "馆藏位置（索书号/架位）")
    private String location;
    @Schema(description = "定价（元，≥10）", example = "79.90")
    @DecimalMin(value = "10.00", message = "价格不能低于10元")
    private BigDecimal price;
    @Schema(description = "封面图 URL")
    private String coverUrl;
    @Schema(description = "内容简介")
    private String description;
    @Schema(description = "馆藏总册数（增减会同步调整可借数，夹取到 [0, totalCount]）", example = "3")
    private Integer totalCount;
}
