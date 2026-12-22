package com.library.ai.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理员自由分析服务单测：模型生成 SQL、守卫拦截重试、执行结果封装与失败降级。
 */
class AdminAnalyticsServiceTest {

    private AdminAnalyticsService service;
    private AiModelFactory aiModelFactory;
    private AnalyticsQueryExecutor queryExecutor;
    private OpenAiChatModel model;
    private AiConfig config;

    @BeforeEach
    void setUp() {
        service = new AdminAnalyticsService();
        aiModelFactory = mock(AiModelFactory.class);
        queryExecutor = mock(AnalyticsQueryExecutor.class);
        model = mock(OpenAiChatModel.class);
        config = new AiConfig(1L, "测试渠道", "openai", "sk-test", "model", "http://localhost", false);
        ReflectionTestUtils.setField(service, "aiModelFactory", aiModelFactory);
        ReflectionTestUtils.setField(service, "queryExecutor", queryExecutor);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        when(aiModelFactory.orderedCandidates()).thenReturn(List.of(config));
        when(aiModelFactory.getOrBuildAnalyticsModel(config)).thenReturn(model);
    }

    private static String draft(String sql) {
        return "{\"sql\":\"" + sql + "\",\"title\":\"各院系借阅情况\",\"chartHint\":\"bar\","
                + "\"note\":\"排除已取消记录\",\"clarification\":\"\"}";
    }

    @Test
    @DisplayName("正常生成并执行：返回图表类型、口径说明、列与行")
    void returnsStructuredResult() {
        String sql = "SELECT department AS `院系`, COUNT(*) AS `借阅量` FROM v_analytics_borrow "
                + "WHERE status <> 4 GROUP BY department LIMIT 100";
        when(model.chat(anyString())).thenReturn(draft(sql.replace("\"", "\\\"")));
        AnalyticsQueryResult queryResult = new AnalyticsQueryResult(
                List.of(new AnalyticsQueryResult.Column("c0", "院系", "string"),
                        new AnalyticsQueryResult.Column("c1", "借阅量", "number")),
                List.of(Map.of("c0", "计算机学院", "c1", 12)), false);
        when(queryExecutor.execute(anyString())).thenReturn(queryResult);

        Map<String, Object> result = service.query("每个院系的借阅情况", 1L, UserType.ADMIN);

        assertThat(result).containsEntry("title", "各院系借阅情况")
                .containsEntry("chartHint", "bar")
                .containsEntry("note", "排除已取消记录")
                .containsEntry("total", 1)
                .containsEntry("truncated", false);
        assertThat(result.get("rows")).isEqualTo(queryResult.rows());
        verify(queryExecutor).execute(sql);
    }

    @Test
    @DisplayName("非管理员直接拒绝 403")
    void rejectsNonAdmin() {
        assertThatThrownBy(() -> service.query("每个院系的借阅情况", 1L, UserType.STUDENT))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403));
        verify(queryExecutor, never()).execute(anyString());
    }

    @Test
    @DisplayName("SQL 被守卫拒绝：带错误提示重试一次后成功")
    void retriesAfterGuardRejection() {
        String bad = draft("SELECT * FROM users");
        String good = draft("SELECT department AS `院系`, COUNT(*) AS `借阅量` FROM v_analytics_borrow GROUP BY department LIMIT 100");
        when(model.chat(anyString())).thenReturn(bad, good);
        when(queryExecutor.execute(anyString())).thenReturn(new AnalyticsQueryResult(List.of(), List.of(), false));

        Map<String, Object> result = service.query("每个院系的借阅情况", 1L, UserType.ADMIN);

        assertThat(result).containsEntry("total", 0);
        assertThat(result).containsEntry("message", "查询成功，但没有符合条件的数据");
        verify(model, times(2)).chat(anyString());
        verify(queryExecutor, never()).execute("SELECT * FROM users");
    }

    @Test
    @DisplayName("模型输出非法 JSON：失败并提示换问法")
    void handlesInvalidJson() {
        when(model.chat(anyString())).thenReturn("这不是 JSON");

        Map<String, Object> result = service.query("每个院系的借阅情况", 1L, UserType.ADMIN);

        assertThat(result).containsEntry("total", 0);
        assertThat((String) result.get("message")).contains("生成失败");
        verify(queryExecutor, never()).execute(anyString());
    }

    @Test
    @DisplayName("模型返回澄清信息：不透传 SQL 执行，直接把澄清要求返回")
    void handlesClarification() {
        when(model.chat(anyString())).thenReturn(
                "{\"sql\":\"\",\"title\":\"\",\"chartHint\":\"table\",\"note\":\"\",\"clarification\":\"请补充时间范围\"}");

        Map<String, Object> result = service.query("借阅情况怎么样", 1L, UserType.ADMIN);

        assertThat((String) result.get("message")).contains("请补充时间范围");
        verify(queryExecutor, never()).execute(anyString());
    }

    @Test
    @DisplayName("模型渠道不可用：返回友好失败信息")
    void handlesNoModelChannel() {
        when(aiModelFactory.orderedCandidates()).thenReturn(List.of());

        Map<String, Object> result = service.query("每个院系的借阅情况", 1L, UserType.ADMIN);

        assertThat((String) result.get("message")).contains("AI 模型服务暂不可用");
        verify(queryExecutor, never()).execute(anyString());
    }

    @Test
    @DisplayName("执行失败：重试一次仍失败后返回统一失败提示，不泄露数据库错误原文")
    void handlesExecutionFailure() {
        String sql = "SELECT department AS `院系`, COUNT(*) AS `借阅量` FROM v_analytics_borrow GROUP BY department LIMIT 100";
        when(model.chat(anyString())).thenReturn(draft(sql));
        when(queryExecutor.execute(anyString()))
                .thenThrow(new IllegalArgumentException("查询执行失败，请检查统计口径、字段或缩小时间范围"));

        Map<String, Object> result = service.query("每个院系的借阅情况", 1L, UserType.ADMIN);

        assertThat(result).containsEntry("total", 0);
        assertThat((String) result.get("message")).contains("数据分析查询生成失败");
        verify(model, times(2)).chat(anyString());
    }
}
