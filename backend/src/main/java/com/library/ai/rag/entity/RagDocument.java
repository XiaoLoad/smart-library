package com.library.ai.rag.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import com.library.ai.rag.mapper.RagDocumentMapper;

/**
 * RAG 知识库文档（rag_documents）。
 * <p>
 * 一篇文档被切分为若干 {@link RagSegment} 入库检索；
 * {@code rawText} 保存解析后的原文，用于按最新 chunkSize 重建索引。
 */
@Data
@Schema(description = "RAG 知识库文档")
public class RagDocument {
    @Schema(description = "文档 ID")
    private Long id;
    @Schema(description = "文档标题")
    private String title;
    /** manual=人工上传, book=书目同步（预留） */
    @Schema(description = "来源类型：manual-人工上传，book-书目同步（预留）")
    private String sourceType;
    /** 来源引用（如 book.id，预留） */
    @Schema(description = "来源引用（如 book.id，预留）")
    private String sourceRef;
    /** public=读者可见, admin=仅管理员 */
    @Schema(description = "可见范围：public-读者可见，admin-仅管理员")
    private String scope;
    /** 1=启用, 0=停用 */
    @Schema(description = "状态：1-启用，0-停用")
    private Integer status;
    /** 片段数（冗余，便于列表展示） */
    @Schema(description = "切片片段数（冗余，便于列表展示）")
    private Integer segmentCount;
    /** 解析后的原文；列表查询不返回该字段（见 RagDocumentMapper.xml） */
    @Schema(description = "解析后的原文（列表查询不返回该字段）")
    private String rawText;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "最后更新时间")
    private LocalDateTime updateTime;
}