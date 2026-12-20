package com.library.booklist.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "书单摘要（我的书单列表）")
public class BookListSummaryVo {
    @Schema(description = "书单 ID")
    private Long id;
    @Schema(description = "书单标题")
    private String title;
    @Schema(description = "书单简介")
    private String description;
    @Schema(description = "来源：0 手动创建 / 1 AI 生成")
    private Integer source;
    @Schema(description = "生成策略文案（AI 书单）")
    private String strategyLabel;
    @Schema(description = "书目总数")
    private Integer bookCount;
    @Schema(description = "已读完本数（按借阅历史统计）")
    private Integer completedCount;
    @Schema(description = "在读数")
    private Integer readingCount;
    @Schema(description = "待取书数")
    private Integer pendingPickupCount;
    @Schema(description = "未开始数")
    private Integer notStartedCount;
    @Schema(description = "完成百分比 0-100")
    private Integer progressPercent;
    @Schema(description = "全部书目封面（按阅读顺序，供书单卡片封面墙使用）")
    private List<BookListCoverVo> coverBooks = new ArrayList<>();
    @Schema(description = "查询参数指定图书时：该书是否已在书单中")
    private Boolean containsBook;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
