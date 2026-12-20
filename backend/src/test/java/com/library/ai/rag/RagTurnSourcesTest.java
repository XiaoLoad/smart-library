package com.library.ai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 一轮对话里知识库引用来源的单测：工具返回带文档名与全文、引用编号跨多次检索连续、
 * 同一片段重复检索不重复登记、未启用与未命中如实返回。
 */
class RagTurnSourcesTest {

    /** 检索替身：按调用顺序依次返回预设结果，并记下每次传入的可见范围 */
    private static final class StubRetriever implements RagRetriever {
        private final List<RagSearchResult> planned = new ArrayList<>();
        private final List<String> scopes = new ArrayList<>();
        private final List<String> queries = new ArrayList<>();
        private boolean enabled = true;

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public RagSearchResult retrieve(String query, int maxResults, double minScore, String scope) {
            queries.add(query);
            scopes.add(scope);
            return planned.isEmpty() ? RagSearchResult.empty() : planned.remove(0);
        }
    }

    private static RagSource segment(String docTitle, String text) {
        return RagSource.of(1, docTitle, text);
    }

    private static Map<String, Object> sourceNo(Map<String, Object> result, int index) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) result.get("items");
        return items.get(index);
    }

    @Test
    @DisplayName("命中资料：返回里每条带文档名、引用编号与片段全文，并附引用要求")
    void hitCarriesTitleNumberAndFullText() {
        StubRetriever retriever = new StubRetriever();
        retriever.planned.add(new RagSearchResult(
                List.of(segment("借阅规则", "每人最多同时借 5 本，借期 30 天。")), false));
        RagTurnSources turn = new RagTurnSources(retriever, false);

        Map<String, Object> result = turn.search("最多能借几本");

        assertThat(result).containsEntry("total", 1);
        assertThat(sourceNo(result, 0)).containsEntry("sourceNo", 1)
                .containsEntry("docTitle", "借阅规则")
                .containsEntry("_content", "每人最多同时借 5 本，借期 30 天。");
        assertThat((String) result.get("message")).contains("[资料 1]").contains("（来源：《文档名》）");
        // 读者只检索公开资料
        assertThat(retriever.scopes).containsExactly(RagIndexService.SCOPE_PUBLIC);
    }

    @Test
    @DisplayName("管理员视角：可见范围为 admin（公开资料加内部规章）")
    void adminUsesAdminScope() {
        StubRetriever retriever = new StubRetriever();
        new RagTurnSources(retriever, true).search("内部规章");

        assertThat(retriever.scopes).containsExactly(RagIndexService.SCOPE_ADMIN);
    }

    @Test
    @DisplayName("多次检索：引用编号连续，同一片段重复命中时沿用原编号")
    void numberingContinuesAcrossSearchesWithoutDuplicates() {
        StubRetriever retriever = new StubRetriever();
        retriever.planned.add(new RagSearchResult(
                List.of(segment("借阅规则", "借期 30 天。"), segment("罚款标准", "逾期每天 0.1 元。")), false));
        retriever.planned.add(new RagSearchResult(
                List.of(segment("借阅规则", "借期 30 天。"), segment("开放时间", "周一至周日 8:00-22:00。")), false));
        RagTurnSources turn = new RagTurnSources(retriever, false);

        Map<String, Object> first = turn.search("借期多久");
        List<Map<String, Object>> emittedFirst = turn.takeNewSources();
        Map<String, Object> second = turn.search("开放时间");
        List<Map<String, Object>> emittedSecond = turn.takeNewSources();

        assertThat(sourceNo(first, 0)).containsEntry("sourceNo", 1);
        assertThat(sourceNo(first, 1)).containsEntry("sourceNo", 2);
        // 第二次检索：重复的「借阅规则」仍是 1 号，新片段接着编号
        assertThat(sourceNo(second, 0)).containsEntry("sourceNo", 1);
        assertThat(sourceNo(second, 1)).containsEntry("sourceNo", 3);

        // rag 事件只推新登记的来源：第一次两条，第二次只有第三条；再取为空
        assertThat(emittedFirst).extracting(s -> s.get("sourceNo")).containsExactly(1, 2);
        assertThat(emittedSecond).extracting(s -> s.get("sourceNo")).containsExactly(3);
        assertThat(turn.takeNewSources()).isEmpty();
        // 推给前端与落库的来源不带片段全文
        assertThat(emittedFirst.get(0)).doesNotContainKey("_content")
                .containsKeys("sourceNo", "docTitle", "snippet");
    }

    @Test
    @DisplayName("落库 JSON：按编号顺序带 sourceNo/docTitle/snippet，没有引用时为 null")
    void persistedJsonOmitsFullText() {
        StubRetriever retriever = new StubRetriever();
        RagTurnSources turn = new RagTurnSources(retriever, false);
        assertThat(turn.toJson(new ObjectMapper())).isNull();

        retriever.planned.add(new RagSearchResult(List.of(segment("借阅规则", "借期 30 天。")), false));
        turn.search("借期");

        assertThat(turn.toJson(new ObjectMapper()))
                .isEqualTo("[{\"sourceNo\":1,\"docTitle\":\"借阅规则\",\"snippet\":\"借期 30 天。\"}]");
    }

    @Test
    @DisplayName("知识库未启用：不去检索，如实返回让模型转告用户")
    void disabledReturnsUnavailableWithoutRetrieving() {
        StubRetriever retriever = new StubRetriever();
        retriever.enabled = false;
        RagTurnSources turn = new RagTurnSources(retriever, false);

        Map<String, Object> result = turn.search("借阅规则");

        assertThat(turn.isEnabled()).isFalse();
        assertThat(result).containsEntry("total", 0);
        assertThat((String) result.get("message")).contains("未启用").contains("不要凭常识编造");
        assertThat(retriever.queries).isEmpty();
        assertThat(turn.takeNewSources()).isEmpty();
    }

    @Test
    @DisplayName("未命中与检索词为空：如实说明，不编造编号")
    void noHitAndBlankQueryAreHonest() {
        StubRetriever retriever = new StubRetriever();
        RagTurnSources turn = new RagTurnSources(retriever, false);

        Map<String, Object> miss = turn.search("馆里有没有恐龙");
        Map<String, Object> blank = turn.search("  ");

        assertThat((String) miss.get("message")).contains("暂未收录相关内容").contains("不要编造");
        assertThat((String) blank.get("message")).contains("检索词为空");
        assertThat(retriever.queries).containsExactly("馆里有没有恐龙");
    }
}
