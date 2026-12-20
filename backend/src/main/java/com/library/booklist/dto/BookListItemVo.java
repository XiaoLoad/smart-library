package com.library.booklist.dto;

import com.library.booklist.service.BookListReadingState;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "书单书目条目")
public class BookListItemVo {
    @Schema(description = "条目 ID")
    private Long itemId;
    @Schema(description = "图书 ID")
    private Long bookId;
    @Schema(description = "书名")
    private String title;
    @Schema(description = "作者")
    private String author;
    @Schema(description = "封面图 URL")
    private String coverUrl;
    @Schema(description = "ISBN")
    private String isbn;
    @Schema(description = "馆藏位置")
    private String location;
    @Schema(description = "图书状态：1 在架 / 0 已下架")
    private Integer bookStatus;
    @Schema(description = "当前可借册数")
    private Integer availableCount;
    @Schema(description = "馆藏总册数")
    private Integer totalCount;
    @Schema(description = "推荐理由/阅读提示")
    private String reason;
    @Schema(description = "阶段内顺序")
    private Integer sortOrder;
    @Schema(description = "阅读状态（由借阅历史推导）")
    private BookListReadingState readingState;
    @Schema(description = "是否已读完（历史上曾归还过，不因重新借阅回退）")
    private Boolean completed;
    @Schema(description = "当前借阅是否已逾期")
    private Boolean overdue;
    @Schema(description = "当前活跃借阅码")
    private String borrowNo;
    @Schema(description = "当前应还时间")
    private LocalDateTime dueTime;
    @Schema(description = "当前取书截止时间")
    private LocalDateTime pickupDeadline;
}
