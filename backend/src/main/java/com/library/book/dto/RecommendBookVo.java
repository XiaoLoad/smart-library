package com.library.book.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 推荐图书项。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "推荐图书项")
public class RecommendBookVo {
    @Schema(description = "图书 ID")
    private Long bookId;
    @Schema(description = "书名")
    private String title;
    @Schema(description = "作者")
    private String author;
    @Schema(description = "封面 URL")
    private String coverUrl;
    @Schema(description = "ISBN")
    private String isbn;
    @Schema(description = "馆藏位置")
    private String location;
    @Schema(description = "可借数量")
    private Integer availableCount;
    @Schema(description = "馆藏总数")
    private Integer totalCount;
    @Schema(description = "推荐理由")
    private String reason;
    @Schema(description = "推荐得分（内部排序用，相似图书接口返回）")
    private Integer score;
}
