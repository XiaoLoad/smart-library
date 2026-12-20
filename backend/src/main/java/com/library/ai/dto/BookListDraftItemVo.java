package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "AI 书单预览书目")
public class BookListDraftItemVo {
    @Schema(description = "图书 ID（馆藏真实 ID）")
    private Long bookId;
    @Schema(description = "书名（服务端从馆藏回填）")
    private String title;
    @Schema(description = "作者")
    private String author;
    @Schema(description = "封面图 URL")
    private String coverUrl;
    @Schema(description = "ISBN")
    private String isbn;
    @Schema(description = "馆藏位置")
    private String location;
    @Schema(description = "当前可借册数")
    private Integer availableCount;
    @Schema(description = "馆藏总册数")
    private Integer totalCount;
    @Schema(description = "图书状态：1 在架 / 0 已下架")
    private Integer bookStatus;
    @Schema(description = "推荐理由/阅读提示")
    private String reason;
    @Schema(description = "是否已读过（历史借阅已归还，保存后将直接计入完成）")
    private Boolean alreadyRead;
}
