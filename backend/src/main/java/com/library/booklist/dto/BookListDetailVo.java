package com.library.booklist.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@Schema(description = "书单详情（导读 + 阅读线 + 阅读进度）")
public class BookListDetailVo {
    @Schema(description = "书单 ID")
    private Long id;
    @Schema(description = "书单标题")
    private String title;
    @Schema(description = "书单简介")
    private String description;
    @Schema(description = "来源：0 手动创建 / 1 AI 生成")
    private Integer source;
    @Schema(description = "阅读导读（Markdown 纯文本）")
    private String guide;
    @Schema(description = "AI 生成元信息")
    private Map<String, Object> generationMeta = new LinkedHashMap<>();
    @Schema(description = "生成策略文案")
    private String strategyLabel;
    @Schema(description = "书目总数")
    private Integer totalCount;
    @Schema(description = "已读完本数")
    private Integer completedCount;
    @Schema(description = "在读数")
    private Integer readingCount;
    @Schema(description = "待取书数")
    private Integer pendingPickupCount;
    @Schema(description = "未开始数")
    private Integer notStartedCount;
    @Schema(description = "完成百分比 0-100")
    private Integer progressPercent;
    @Schema(description = "下一本建议阅读的条目 ID")
    private Long nextItemId;
    @Schema(description = "下一本建议阅读的图书 ID")
    private Long nextBookId;
    @Schema(description = "下一本建议阅读的书名")
    private String nextBookTitle;
    @Schema(description = "阅读线阶段")
    private List<BookListStageVo> stages = new ArrayList<>();
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
