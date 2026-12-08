package com.library.ai.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工具返回的呈现说明单测：会出卡片的查询把卡片编号与引用写法附在给模型的结果里，
 * 其它结果原样返回——写操作、非卡片查询的结果里混进「请写 [卡片 cN]」会误导模型。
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
}
