package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "发布公告请求（管理员）")
public class AnnouncementAddRequest {
    @Schema(description = "公告标题")
    @NotBlank(message = "标题不能为空")
    private String title;
    @Schema(description = "公告正文")
    @NotBlank(message = "内容不能为空")
    private String content;
    @Schema(description = "是否置顶（true 置顶 / false 或不传为普通）", example = "false")
    private Boolean top;
}
