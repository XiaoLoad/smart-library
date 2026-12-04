package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * RAG 文档「粘贴文本」录入请求。
 */
@Data
@Schema(description = "RAG 文档粘贴文本录入请求（管理员）")
public class RagTextRequest {
    @Schema(description = "文档标题")
    @NotBlank(message = "文档标题不能为空")
    private String title;
    @Schema(description = "可见范围：public=读者可见（默认），admin=仅管理员", example = "public")
    private String scope;
    @Schema(description = "文档正文（纯文本）")
    @NotBlank(message = "文档内容不能为空")
    private String content;
}
