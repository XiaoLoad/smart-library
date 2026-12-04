package com.library.ai.rag.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * RAG 知识库切片（rag_segments）。
 * <p>
 * {@code embedding} 为 float32 小端序字节（512 维 = 2048 字节）。
 */
@Data
@Schema(description = "RAG 知识库切片")
public class RagSegment {
    @Schema(description = "切片 ID")
    private Long id;
    @Schema(description = "所属文档 ID")
    private Long documentId;
    /** 片段序号，从 0 开始 */
    @Schema(description = "片段序号，从 0 开始")
    private Integer seq;
    /** 片段原文 */
    @Schema(description = "片段原文")
    private String content;
    /** 向量：float32 小端序；列表查询不返回该字段 */
    @Schema(description = "向量字节（float32 小端序，512 维；列表查询不返回该字段）")
    private byte[] embedding;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    // 以下为非表字段：检索/加载时由 rag_documents 关联带出，用于拼 TextSegment metadata
    @Schema(description = "所属文档标题（联表带出，非表字段）")
    private String docTitle;
    @Schema(description = "所属文档可见范围（联表带出，非表字段）")
    private String docScope;
}