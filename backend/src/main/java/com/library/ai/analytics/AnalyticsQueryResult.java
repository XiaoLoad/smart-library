package com.library.ai.analytics;

import java.util.List;
import java.util.Map;

/**
 * 管理员自由分析查询结果：列定义 + 行数据 + 是否因上限截断。
 */
public record AnalyticsQueryResult(List<Column> columns, List<Map<String, Object>> rows, boolean truncated) {

    /**
     * 列定义：key 为稳定的行数据键（c0、c1…），label 为 SQL 列别名（通常为中文），type 为 number/date/string。
     */
    public record Column(String key, String label, String type) {
    }
}
