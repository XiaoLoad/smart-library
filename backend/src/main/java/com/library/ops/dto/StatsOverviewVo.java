package com.library.ops.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 仪表盘统计概览。
 * <p>
 * 口径由 token 身份决定（管理员=全馆，读者=个人），不接受外部参数。
 * 读者视角的 operations 仅含个人字段，未返回字段不会出现在响应中。
 */
@Data
@Schema(description = "仪表盘统计概览（管理员=全馆口径，读者=个人口径）")
public class StatsOverviewVo {
    @Schema(description = "统计卡片数组（不同角色卡片集合不同）")
    private List<StatCardVo> stats;
    @Schema(description = "运营/待办数据（管理员含全馆运营字段，读者仅个人待办）")
    private OperationsVo operations;
    @Schema(description = "近 6 个月借还趋势")
    private BorrowTrendVo borrowTrend;
    @Schema(description = "热门图书 Top8（按真实借阅次数）")
    private List<HotBookVo> hotBooks;
    @Schema(description = "借阅分类分布（按真实借阅次数，一级分类）")
    private List<NameValueVo> categoryDist;
    @Schema(description = "藏书分类分布（按馆藏图书）")
    private List<CategoryBookVo> categoryBookDist;
    @Schema(description = "馆藏总量汇总")
    private CollectionVo collection;

    @Data
    @Schema(description = "统计卡片")
    public static class StatCardVo {
        @Schema(description = "卡片标识（如 books / outside / overdue）")
        private String key;
        @Schema(description = "卡片标题")
        private String label;
        @Schema(description = "统计值（可能是整数或金额）")
        private Object value;
        @Schema(description = "单位（册/人/本/元）")
        private String unit;
        @Schema(description = "图标名")
        private String icon;
        @Schema(description = "趋势/补充说明文案")
        private String trend;
        @Schema(description = "是否以警示样式展示")
        private Boolean danger;
    }

    @Data
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "运营/待办数据")
    public static class OperationsVo {
        @Schema(description = "待取书数量")
        private Long pendingPickup;
        @Schema(description = "待确认归还数量")
        private Long pendingReturnConfirm;
        @Schema(description = "逾期数量")
        private Long overdue;
        @Schema(description = "馆外流通数量（借阅中+逾期+待确认归还）")
        private Long outsideCount;
        @Schema(description = "今日借出数量（仅管理员）")
        private Long todayBorrow;
        @Schema(description = "近 30 天新增图书种数（仅管理员）")
        private Long monthNewBooks;
        @Schema(description = "未缴罚款合计（元，字符串）")
        private String unpaidFineAmount;
        @Schema(description = "近 30 天活跃读者数（仅管理员）")
        private Long activeReaders30d;
        @Schema(description = "在办状态分布（仅管理员，环图用）")
        private List<NameValueVo> activeStatusDist;
    }

    @Data
    @Schema(description = "借还趋势（近 6 个月）")
    public static class BorrowTrendVo {
        @Schema(description = "月份标签，如 [\"7月\",\"8月\"...]")
        private List<String> months;
        @Schema(description = "各月借出数量（按实际取书时间）")
        private List<Long> borrow;
        @Schema(description = "各月归还数量（按归还时间）")
        @JsonProperty("return")
        private List<Long> returnCount;
    }

    @Data
    @Schema(description = "热门图书项")
    public static class HotBookVo {
        @Schema(description = "排名（从 1 开始）")
        private Integer rank;
        @Schema(description = "图书 ID")
        private Long bookId;
        @Schema(description = "书名")
        private String title;
        @Schema(description = "作者")
        private String author;
        @Schema(description = "封面 URL")
        private String coverUrl;
        @Schema(description = "可借数量")
        private Integer availableCount;
        @Schema(description = "馆藏总数")
        private Integer totalCount;
        @Schema(description = "借阅次数")
        private Long count;
    }

    @Data
    @Schema(description = "名称-数值项")
    public static class NameValueVo {
        @Schema(description = "名称")
        private String name;
        @Schema(description = "数值")
        private Long value;
    }

    @Data
    @Schema(description = "藏书分类分布项")
    public static class CategoryBookVo {
        @Schema(description = "分类名称")
        private String name;
        @Schema(description = "图书种数")
        private Long titles;
        @Schema(description = "册数")
        private Long copies;
        @Schema(description = "可借册数")
        private Long availableCopies;
    }

    @Data
    @Schema(description = "馆藏总量汇总")
    public static class CollectionVo {
        @Schema(description = "图书种数")
        private Integer titles;
        @Schema(description = "馆藏册数")
        private Long copies;
        @Schema(description = "可借册数")
        private Long availableCopies;
    }
}
