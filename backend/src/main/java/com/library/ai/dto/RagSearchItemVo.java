package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * RAG 检索测试命中片段。
 */
@Data
@Schema(description = "RAG 检索测试命中片段")
public class RagSearchItemVo {
    @Schema(description = "引用编号（从 1 开始，供正文引用标注）")
    private Integer sourceNo;
    @Schema(description = "所属文档标题")
    private String docTitle;
    @Schema(description = "命中片段内容")
    private String content;
    @Schema(description = "相似度分数（0~1，检索实现未暴露分数时为空）")
    private Double score;
    @Schema(description = "结果是否因数量上限被截断")
    private boolean truncated;
}
