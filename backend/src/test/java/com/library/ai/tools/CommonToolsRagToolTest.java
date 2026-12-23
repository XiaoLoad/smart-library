package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 知识库检索工具的单测：没有可用的检索时如实返回；工具事件的前端快照不带上
 * 只给模型看的字段（下划线开头，如片段全文），而返回给模型的原对象不受影响。
 */
class CommonToolsRagToolTest {

    /** 只带 ObjectMapper 的工具上下文：快照序列化要用，其余依赖本测试用不到 */
    private static AiToolContext bareContext() {
        return new AiToolContext(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, new ObjectMapper(), null, null, null);
    }

    @Test
    @DisplayName("没有注入知识库检索：工具如实返回「未启用」，不编造资料")
    void toolWithoutLookupReturnsUnavailable() {
        CommonTools tools = new CommonTools(1L, 1, bareContext());

        Map<String, Object> result = tools.searchLibraryRules("最多能借几本");

        assertThat(result).containsEntry("total", 0);
        assertThat((String) result.get("message")).contains("未启用").contains("不要凭常识编造");
    }

    @Test
    @DisplayName("前端快照不带下划线开头的字段：只给模型看的片段全文不进工具事件")
    void snapshotDropsModelOnlyFields() {
        BaseLibraryTools tools = new BaseLibraryTools(1L, 1, bareContext()) { };
        List<String> snapshots = new ArrayList<>();
        tools.setEventEmitter((toolName, phase, detail, data) -> {
            if (data != null) {
                snapshots.add(data);
            }
            return null;
        });
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sourceNo", 1);
        item.put("docTitle", "借阅规则");
        item.put("_content", "很长的片段全文，只给模型看");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", 1);
        result.put("items", List.of(item));
        result.put("_note", "只给模型看的说明");

        Map<String, Object> returned = tools.withEvent("searchLibraryRules", "检索：借阅规则", v -> result);

        // 返回给模型的原对象原封不动；前端快照里只剩展示要用的字段
        assertThat(returned).isSameAs(result);
        assertThat(returned.get("items")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .first().extracting("sourceNo").isEqualTo(1);
        assertThat(snapshots).hasSize(1);
        assertThat(snapshots.get(0))
                .contains("\"sourceNo\":1").contains("\"docTitle\":\"借阅规则\"")
                .doesNotContain("_content").doesNotContain("_note");
    }
}
