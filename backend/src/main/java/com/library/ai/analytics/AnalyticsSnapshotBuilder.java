package com.library.ai.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * analytics_result 工具快照投影：列固定、行数按字符上限动态裁剪，保证前端拿到的 JSON 始终合法。
 */
public final class AnalyticsSnapshotBuilder {

    /** 为 type/title/note/total 等顶层字段预留的长度，避免裁剪后拼上 type 超限 */
    private static final int RESERVED_LEN = 512;
    /** 超限时每次裁剪的行数比例分母（至少裁 1 行） */
    private static final int TRIM_DIVISOR = 5;

    private AnalyticsSnapshotBuilder() {
    }

    public static Map<String, Object> build(Map<?, ?> source, int maxLen, ObjectMapper objectMapper) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("title", source.get("title"));
        snap.put("chartHint", source.get("chartHint"));
        snap.put("note", source.get("note"));
        if (source.get("message") != null) {
            snap.put("message", source.get("message"));
        }
        if (source.get("total") != null) {
            snap.put("total", source.get("total"));
        }
        snap.put("columns", source.get("columns"));
        List<?> rows = source.get("rows") instanceof List<?> list
                ? new ArrayList<>(list) : new ArrayList<>();
        snap.put("rows", rows);
        snap.put("truncated", Boolean.TRUE.equals(source.get("truncated")));
        int limit = maxLen - RESERVED_LEN;
        try {
            String json = objectMapper.writeValueAsString(snap);
            while (json.length() > limit && !rows.isEmpty()) {
                int remove = Math.max(1, rows.size() / TRIM_DIVISOR);
                rows = new ArrayList<>(rows.subList(0, Math.max(0, rows.size() - remove)));
                snap.put("rows", rows);
                snap.put("truncated", true);
                json = objectMapper.writeValueAsString(snap);
            }
            return snap;
        } catch (Exception e) {
            snap.put("rows", new ArrayList<>());
            return snap;
        }
    }
}
