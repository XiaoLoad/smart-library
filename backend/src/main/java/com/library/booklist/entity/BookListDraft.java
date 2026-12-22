package com.library.booklist.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 书单对话草稿实体（对应 booklist_drafts 表）。
 * <p>
 * payload 保存 AI 预览快照 JSON；对话内调整只更新该草稿并递增版本，保存后才生成正式书单。
 */
@Data
@Schema(description = "AI 书单对话草稿")
public class BookListDraft {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "所有者（读者用户 ID）")
    private Long userId;
    @Schema(description = "状态：0 草稿 / 1 已保存 / 2 已作废")
    private Integer status;
    @Schema(description = "草稿版本号，每次对话调整递增")
    private Integer revision;
    @Schema(description = "预览快照 JSON")
    private String payload;
    @Schema(description = "保存生成的正式书单 ID")
    private Long savedListId;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
