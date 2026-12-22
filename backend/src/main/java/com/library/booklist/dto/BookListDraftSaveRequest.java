package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 保存 AI 书单草稿入参：标题/简介可覆盖，省略时沿用草稿内容。
 */
@Data
@Schema(description = "保存 AI 书单草稿入参（字段均可省略，省略时沿用草稿内容）")
public class BookListDraftSaveRequest {
    @Schema(description = "可选：保存时的书单标题（不超过60字）")
    @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "书单标题不能包含换行或控制字符")
    @Size(max = BookListLimits.TITLE_MAX_LEN, message = "书单标题不能超过60字")
    private String title;
    @Schema(description = "可选：保存时的书单简介（不超过200字）")
    @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "书单简介不能包含换行或控制字符")
    @Size(max = BookListLimits.DESCRIPTION_MAX_LEN, message = "书单简介不能超过200字")
    private String description;
}
