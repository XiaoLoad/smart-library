package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * RAG 检索/切分参数更新请求。
 * <p>
 * 字段留空表示保持原值；{@code embeddingModel} / {@code embeddingDim} 不可由前端修改
 * （由后端在重建索引后回写）。
 */
@Data
@Schema(description = "RAG 参数更新请求（管理员，字段留空=保持原值）")
public class RagConfigRequest {
    @Schema(description = "RAG 总开关（false 时对话里的知识库检索工具返回「未启用」；检索测试不受影响）", example = "true")
    private Boolean enabled;
    @Schema(description = "检索返回片段数（1~20）", example = "5")
    private Integer maxResults;
    @Schema(description = "相似度下限（0~1，低于该分数的片段不返回）", example = "0.5")
    private Double minScore;
    @Schema(description = "切片字数（100~2000，修改后需全量重建索引）", example = "500")
    private Integer chunkSize;
    @Schema(description = "切片重叠字数（0 ≤ overlap < chunkSize）", example = "50")
    private Integer chunkOverlap;
}
