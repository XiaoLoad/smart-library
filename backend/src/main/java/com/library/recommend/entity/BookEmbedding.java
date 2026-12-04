package com.library.recommend.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 图书向量（book_embeddings）。
 * <p>
 * 每本启用状态的图书对应一行：参与向量化的拼接文本 + float32 小端序向量。
 * 仅供智能检索的语义召回使用，与 RAG 知识库（rag_segments）相互独立。
 */
@Data
@Schema(description = "图书向量（智能检索语义召回数据）")
public class BookEmbedding {
    @Schema(description = "记录 ID")
    private Long id;
    @Schema(description = "图书 ID")
    private Long bookId;
    /** 参与向量化的拼接文本（书名+作者+出版社+分类+简介），用于重建索引与排查 */
    @Schema(description = "参与向量化的拼接文本（书名+作者+出版社+分类+简介）")
    private String content;
    /** 向量：float32 小端序；列表查询不返回该字段 */
    @Schema(description = "向量字节（float32 小端序；列表查询不返回该字段）")
    private byte[] embedding;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "最后更新时间")
    private LocalDateTime updateTime;

    // 非表字段：加载/召回时由 books 关联带出，供检索结果直接展示
    @Schema(description = "书名（联表带出，非表字段）")
    private String title;
    @Schema(description = "作者（联表带出，非表字段）")
    private String author;
    @Schema(description = "封面 URL（联表带出，非表字段）")
    private String coverUrl;
    @Schema(description = "可借数量（联表带出，非表字段）")
    private Integer availableCount;
    @Schema(description = "馆藏总数（联表带出，非表字段）")
    private Integer totalCount;
}
