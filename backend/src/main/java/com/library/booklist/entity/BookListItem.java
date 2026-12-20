package com.library.booklist.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 书单书目条目（对应 booklist_items 表）。
 * <p>
 * 同一书单内图书唯一（uk_booklist_book），并发添加由唯一键兜底。
 */
@Data
@Schema(description = "书单书目条目")
public class BookListItem {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "所属书单 ID")
    private Long booklistId;
    @Schema(description = "所属阶段 ID")
    private Long stageId;
    @Schema(description = "图书 ID")
    private Long bookId;
    @Schema(description = "阶段内阅读顺序")
    private Integer sortOrder;
    @Schema(description = "推荐理由/阅读提示")
    private String reason;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
