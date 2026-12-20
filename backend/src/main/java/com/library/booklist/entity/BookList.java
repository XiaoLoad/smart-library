package com.library.booklist.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 读者书单实体（对应 booklists 表）。
 * <p>
 * 阅读进度不落库：由借阅记录实时推导，避免书单状态与借阅状态不一致。
 */
@Data
@Schema(description = "读者书单")
public class BookList {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "所有者（读者用户 ID）")
    private Long userId;
    @Schema(description = "书单标题")
    private String title;
    @Schema(description = "书单简介")
    private String description;
    @Schema(description = "来源：0 手动创建 / 1 AI 生成")
    private Integer source;
    @Schema(description = "阅读导读（Markdown 纯文本）")
    private String guide;
    @Schema(description = "AI 生成元信息 JSON")
    private String generationMeta;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
