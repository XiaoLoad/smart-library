package com.library.ai.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理员自由分析服务：把自然语言问题转成受控只读 SQL 并执行，返回通用表格/图表数据结构。
 * <p>
 * 采用「工具内部二次调用模型生成 SQL」而不是让主对话模型直接写 SQL：
 * schema 与 Golden SQL 不污染主对话上下文，安全校验/重试/审计集中在服务内；
 * 安全底线由 {@link AnalyticsQueryGuard} 与 {@link AnalyticsQueryExecutor} 强制保证。
 */
@Slf4j
@Service
public class AdminAnalyticsService {

    private static final int MAX_QUESTION_LEN = 200;
    private static final int MAX_SQL_ATTEMPTS = 2;
    private static final int MODEL_MAX_CHANNELS = 2;
    private static final int MAX_TITLE_LEN = 40;
    private static final int MAX_NOTE_LEN = 200;
    private static final int MAX_CLARIFY_LEN = 200;
    private static final int MAX_ERROR_FEEDBACK_LEN = 160;
    private static final Set<String> CHART_HINTS = Set.of("auto", "bar", "line", "table");

    @Autowired
    private AiModelFactory aiModelFactory;
    @Autowired
    private AnalyticsQueryExecutor queryExecutor;
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 执行管理员数据分析问题，始终返回可直接给工具/前端使用的结构：
     * title/chartHint/note/columns/rows/total/truncated，失败或需要澄清时附带 message。
     */
    public Map<String, Object> query(String rawQuestion, Long userId, Integer userType) {
        if (userType == null || userType != UserType.ADMIN) {
            throw new BusinessException(403, "仅管理员可使用数据分析");
        }
        String question = normalizeQuestion(rawQuestion);
        if (question == null) {
            return failure("请输入要分析的问题（不超过 " + MAX_QUESTION_LEN + " 字）");
        }
        String defaultTitle = truncate(question, MAX_TITLE_LEN);
        String correction = null;
        for (int attempt = 0; attempt < MAX_SQL_ATTEMPTS; attempt++) {
            String raw = callModel(AnalyticsPromptBuilder.build(question, correction));
            if (raw == null) {
                return failure("AI 模型服务暂不可用或未配置渠道，请稍后重试");
            }
            Draft draft = parseDraft(raw);
            if (draft == null) {
                correction = "输出不是合法 JSON，请严格按约定 JSON 对象输出";
                continue;
            }
            if (isBlank(draft.sql())) {
                String clarify = truncate(draft.clarification(), MAX_CLARIFY_LEN);
                return failure(isBlank(clarify) ? "无法生成分析 SQL，请换一种问法"
                        : "需要补充信息：" + clarify);
            }
            String validated;
            try {
                validated = AnalyticsQueryGuard.validate(draft.sql());
            } catch (IllegalArgumentException e) {
                correction = truncate(e.getMessage(), MAX_ERROR_FEEDBACK_LEN);
                log.warn("[AI分析] SQL 校验未通过（第{}次）：{}", attempt + 1, correction);
                continue;
            }
            try {
                long start = System.currentTimeMillis();
                AnalyticsQueryResult result = queryExecutor.execute(validated);
                long costMs = System.currentTimeMillis() - start;
                log.info("[AI分析] 查询成功 admin={} rows={} truncated={} costMs={} question={} sql={}",
                        userId, result.rows().size(), result.truncated(), costMs, question, validated);
                return success(draft, defaultTitle, result);
            } catch (RuntimeException e) {
                correction = truncate(e.getMessage(), MAX_ERROR_FEEDBACK_LEN);
                log.warn("[AI分析] 查询执行失败（第{}次）：{}", attempt + 1, correction);
            }
        }
        return failure("数据分析查询生成失败，请尝试补充时间范围或统计口径后重试");
    }

    private String callModel(String prompt) {
        List<AiConfig> configs;
        try {
            configs = aiModelFactory.orderedCandidates();
        } catch (Exception e) {
            log.warn("[AI分析] 读取 AI 渠道失败：{}", aiModelFactory.truncateAttempt(e));
            return null;
        }
        int attempts = 0;
        for (AiConfig cfg : configs) {
            if (attempts >= MODEL_MAX_CHANNELS) {
                break;
            }
            if (cfg == null || cfg.apiKey() == null || cfg.apiKey().isBlank()) {
                continue;
            }
            attempts++;
            try {
                String raw = aiModelFactory.getOrBuildAnalyticsModel(cfg).chat(prompt);
                if (raw != null && !raw.isBlank()) {
                    return raw;
                }
            } catch (Exception e) {
                log.warn("[AI分析] 模型渠道调用失败，渠道={}：{}",
                        aiModelFactory.channelLabel(cfg), aiModelFactory.truncateAttempt(e));
            }
        }
        return null;
    }

    private Draft parseDraft(String raw) {
        String text = raw.strip();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            text = firstLineEnd >= 0 ? text.substring(firstLineEnd + 1).strip() : text;
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - "```".length()).strip();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(text.substring(start, end + 1));
            if (node == null || !node.isObject()) {
                return null;
            }
            return new Draft(textField(node, "sql"), textField(node, "title"), textField(node, "chartHint"),
                    textField(node, "note"), textField(node, "clarification"));
        } catch (Exception e) {
            return null;
        }
    }

    private String textField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private Map<String, Object> success(Draft draft, String defaultTitle, AnalyticsQueryResult result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", nonBlank(draft.title(), defaultTitle));
        m.put("chartHint", normalizeChartHint(draft.chartHint()));
        m.put("note", draft.note() == null ? "" : truncate(draft.note(), MAX_NOTE_LEN));
        m.put("columns", result.columns());
        m.put("rows", result.rows());
        m.put("total", result.rows().size());
        m.put("truncated", result.truncated());
        if (result.rows().isEmpty()) {
            m.put("message", "查询成功，但没有符合条件的数据");
        }
        return m;
    }

    private Map<String, Object> failure(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "数据分析");
        m.put("chartHint", "table");
        m.put("note", "");
        m.put("columns", List.of());
        m.put("rows", List.of());
        m.put("total", 0);
        m.put("truncated", false);
        m.put("message", message);
        return m;
    }

    private String normalizeChartHint(String hint) {
        if (hint == null) {
            return "auto";
        }
        String normalized = hint.strip().toLowerCase(Locale.ROOT);
        return CHART_HINTS.contains(normalized) ? normalized : "auto";
    }

    private String normalizeQuestion(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\p{Cntrl}\\s\\u3000]+", " ").strip();
        if (cleaned.isEmpty()) {
            return null;
        }
        return truncate(cleaned, MAX_QUESTION_LEN);
    }

    private String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : truncate(value.strip(), MAX_TITLE_LEN);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private record Draft(String sql, String title, String chartHint, String note, String clarification) {
    }
}
