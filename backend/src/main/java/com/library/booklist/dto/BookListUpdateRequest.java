package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "修改书单基本信息入参")
public class BookListUpdateRequest {
    @Schema(description = "书单标题")
    @NotBlank(message = "书单标题不能为空")
    @Size(max = BookListLimits.TITLE_MAX_LEN, message = "书单标题不能超过60字")
    private String title;
    @Schema(description = "书单简介")
    @Size(max = BookListLimits.DESCRIPTION_MAX_LEN, message = "书单简介不能超过200字")
    private String description;
    @Schema(description = "阅读导读（Markdown 纯文本）")
    @Size(max = BookListLimits.GUIDE_MAX_LEN, message = "导读不能超过4000字")
    private String guide;
}
