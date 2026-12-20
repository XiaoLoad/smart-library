package com.library.booklist.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "书单摘要中的书目封面（按阅读顺序返回全部书目）")
public class BookListCoverVo {
    @Schema(description = "图书 ID")
    private Long bookId;
    @Schema(description = "书名（无封面时用于前端生成占位封面）")
    private String title;
    @Schema(description = "封面图 URL，可为空")
    private String coverUrl;
}
