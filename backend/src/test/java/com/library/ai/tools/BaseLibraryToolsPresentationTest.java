package com.library.ai.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工具返回的呈现说明单测：会出卡片的查询把卡片编号与引用写法附在给模型的结果里，
 * 其它结果原样返回——写操作、非卡片查询的结果里混进「请写 [卡片 cN]」会误导模型。
 * <p>
 * 另覆盖写门禁的档位分支：自动执行档直接执行、影响面大的工具保留确认、门禁未装配时拒绝。
 */
class BaseLibraryToolsPresentationTest {

    private static Map<String, Object> result() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", 2);
        result.put("items", List.of());
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> presentation(Object presented) {
        return (Map<String, Object>) ((Map<?, ?>) presented).get("_presentation");
    }

    @Test
    @DisplayName("会出卡片的查询：附上卡片编号与引用写法，原结果对象不被改动")
    void attachesCardIdAndReferenceHint() {
        Map<String, Object> origin = result();

        Map<String, Object> presented = BaseLibraryTools.withPresentation(origin, "queryBooks", "c1");

        assertThat(presented).isNotSameAs(origin);
        assertThat(origin).doesNotContainKey("_presentation");
        assertThat(presented.get("total")).isEqualTo(2);
        assertThat(presentation(presented).get("card")).isEqualTo("c1");
        assertThat((String) presentation(presented).get("note"))
                .contains("[卡片 c1]")
                .contains("不写就不会显示")
                .doesNotContain("categoryId");
    }

    @Test
    @DisplayName("分类查询：说明里点明「只为拿 categoryId 再查书就不要引用」")
    void categoryToolExplainsPrerequisiteCase() {
        String note = (String) presentation(
                BaseLibraryTools.withPresentation(result(), "queryCategories", "c2")).get("note");

        assertThat(note).contains("[卡片 c2]").contains("categoryId");
    }

    @Test
    @DisplayName("不出卡片的结果（没拿到卡片编号）原样返回")
    void resultWithoutCardIdIsUntouched() {
        Map<String, Object> origin = result();

        assertThat(BaseLibraryTools.withPresentation(origin, "applyBorrow", null)).isSameAs(origin);
    }

    @Test
    @DisplayName("结果不是结构化对象时无法附加说明，原样返回")
    void nonMapResultIsUntouched() {
        String origin = "纯文本结果";

        assertThat(BaseLibraryTools.withPresentation(origin, "queryBooks", "c1")).isSameAs(origin);
    }

    @Test
    @DisplayName("逐笔确认档：写操作被拦截，返回里带授权卡编号与引用写法")
    void interceptedWriteCarriesAuthCardHint() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((toolName, title, rows, args) -> "c2");

        Map<String, Object> pending = tools.withWriteEvent("applyBorrow", "借阅《活着》", List.of(), Map.of(),
                v -> Collections.<String, Object>singletonMap("success", true));

        assertThat(pending).containsEntry("awaitingConfirm", true).containsEntry("queued", true);
        assertThat(presentation(pending).get("card")).isEqualTo("c2");
        assertThat((String) presentation(pending).get("note")).contains("[卡片 c2]").contains("末尾");
    }

    @Test
    @DisplayName("批量档：只累积、不单独发卡，返回里没有授权卡编号")
    void batchedWriteHasNoAuthCardHint() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.BATCH);
        tools.setBatchCollector((toolName, title, rows, args) -> null);

        Map<String, Object> pending = tools.withWriteEvent("applyBorrow", "借阅《活着》", List.of(), Map.of(),
                v -> Collections.<String, Object>singletonMap("success", true));

        assertThat(pending).containsEntry("batched", true);
        assertThat(pending).doesNotContainKey("_presentation");
    }

    /** 被拦截时传入的执行逻辑不该被调用：一旦调用就让它直接炸掉测试 */
    private static Function<Void, Map<String, Object>> mustNotRun() {
        return v -> {
            throw new AssertionError("被门禁拦截的写操作不应被执行");
        };
    }

    @Test
    @DisplayName("自动执行档：普通写操作直接执行，不走授权")
    void autoModeRunsOrdinaryWriteDirectly() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.AUTO);

        Map<String, Object> result = tools.withWriteEvent("adminCancelPickup", "取消待取书", List.of(), Map.of(),
                v -> Collections.<String, Object>singletonMap("success", true));

        assertThat(result).containsEntry("success", true).doesNotContainKey("awaitingConfirm");
    }

    @Test
    @DisplayName("自动执行档：批量催还与批量柜台办理仍被拦截，等待用户确认")
    void autoModeStillInterceptsHighImpactWrites() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.AUTO);
        tools.setBatchCollector((toolName, title, rows, args) -> "c1");

        for (String tool : List.of("adminUrgeOverdue", "adminCounterProcessBatch")) {
            Map<String, Object> pending = tools.withWriteEvent(tool, "批量操作", List.of(), Map.of(), mustNotRun());

            assertThat(pending).containsEntry("awaitingConfirm", true).containsEntry("queued", true);
            assertThat(presentation(pending).get("card")).isEqualTo("c1");
        }
    }

    @Test
    @DisplayName("门禁未装配（收集器与处理器都缺失）：写操作被拒绝，不执行")
    void gateNotInitializedRejectsWrite() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.CONFIRM);

        Map<String, Object> rejected = tools.withWriteEvent("applyBorrow", "借阅《活着》", List.of(), Map.of(),
                mustNotRun());

        assertThat(rejected).containsEntry("success", false)
                .containsEntry("rejected", true)
                .containsEntry("awaitingConfirm", false);

        // auto 档下保留确认的工具同样要经过授权：门禁未装配时一样拒绝
        tools.setPermissionMode(PermissionMode.AUTO);
        assertThat(tools.withWriteEvent("adminUrgeOverdue", "批量催还", List.of(), Map.of(), mustNotRun()))
                .containsEntry("rejected", true);
    }

    @Test
    @DisplayName("批量档收集器缺失：退回逐笔确认，仍不执行")
    void batchWithoutCollectorFallsBackToSingleConfirm() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.BATCH);
        List<String> requested = new ArrayList<>();
        tools.setConfirmHandler((toolName, title, rows, args) -> requested.add(toolName));

        Map<String, Object> pending = tools.withWriteEvent("applyBorrow", "借阅《活着》", List.of(), Map.of(),
                mustNotRun());

        assertThat(requested).containsExactly("applyBorrow");
        assertThat(pending).containsEntry("awaitingConfirm", true);
    }

    @Test
    @DisplayName("本轮已被用户停止：写工具不执行、不进收集器，返回「已停止」结果")
    void cancelledTurnStopsWriteTool() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.CONFIRM);
        List<String> collected = new ArrayList<>();
        tools.setBatchCollector((toolName, title, rows, args) -> {
            collected.add(toolName);
            return "c1";
        });
        tools.setCancelChecker(() -> true);

        Map<String, Object> stopped = tools.withWriteEvent("adminUrgeOverdue", "批量催还", List.of(), Map.of(),
                mustNotRun());

        assertThat(stopped).containsEntry("success", false)
                .containsEntry("cancelled", true)
                .containsEntry("awaitingConfirm", false);
        assertThat(collected).isEmpty();
    }

    @Test
    @DisplayName("本轮已被用户停止：自动执行档下的写工具同样不执行")
    void cancelledTurnStopsWriteToolEvenInAutoMode() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.AUTO);
        tools.setCancelChecker(() -> true);

        assertThat(tools.withWriteEvent("applyBorrow", "借阅《活着》", List.of(), Map.of(), mustNotRun()))
                .containsEntry("cancelled", true);
    }

    @Test
    @DisplayName("本轮已被用户停止：只读工具同样不执行，也不发工具事件")
    void cancelledTurnStopsReadTool() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        List<String> events = new ArrayList<>();
        tools.setEventEmitter((toolName, phase, detail, data) -> {
            events.add(toolName + ":" + phase);
            return null;
        });
        tools.setCancelChecker(() -> true);

        Map<String, Object> stopped = tools.withEvent("queryBooks", "检索", mustNotRun());

        assertThat(stopped).containsEntry("cancelled", true);
        assertThat(events).isEmpty();
    }

    @Test
    @DisplayName("本轮未被停止：工具入口照常执行")
    void turnNotCancelledRunsNormally() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, null) { };
        tools.setPermissionMode(PermissionMode.AUTO);
        tools.setCancelChecker(() -> false);

        Map<String, Object> result = tools.withWriteEvent("adminCancelPickup", "取消待取书", List.of(), Map.of(),
                v -> Collections.<String, Object>singletonMap("success", true));

        assertThat(result).containsEntry("success", true).doesNotContainKey("cancelled");
    }
}
