package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "书单书目入参")
public class BookListItemRequest {
    @Schema(description = "图书 ID")
    @NotNull(message = "图书ID不能为空")
    private Long bookId;
    @Schema(description = "推荐理由/阅读提示")
    @Size(max = BookListLimits.REASON_MAX_LEN, message = "推荐理由不能超过200字")
    private String reason;
}
