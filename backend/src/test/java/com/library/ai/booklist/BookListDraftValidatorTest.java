package com.library.ai.booklist;

import com.library.ai.dto.BookListDraftStageVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AI 书单草稿校验单测：只接受候选池内图书，过滤编造书目并从候选补齐。
 */
class BookListDraftValidatorTest {

    private final BookListDraftValidator validator = new BookListDraftValidator();

    private BookListCandidate candidate(long id, String title) {
        return new BookListCandidate(id, title, "作者" + id, "", "isbn" + id, "A区", 2, 3, 1,
                "简介" + id, "推荐理由" + id, false);
    }

    private Map<Long, BookListCandidate> mapOf(List<BookListCandidate> list) {
        Map<Long, BookListCandidate> map = new LinkedHashMap<>();
        for (BookListCandidate c : list) {
            map.put(c.bookId(), c);
        }
        return map;
    }

    private int itemCount(List<BookListDraftStageVo> stages) {
        int n = 0;
        for (BookListDraftStageVo s : stages) {
            n += s.getItems().size();
        }
        return n;
    }

    @Test
    @DisplayName("合法 JSON（含 markdown 围栏）：保留模型标题、导读、阶段与理由")
    void parsesValidJsonWithFence() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"), candidate(2, "活着"));
        String raw = """
                ```json
                {"title":"科幻入门","description":"从三体开始","guide":"## 导读\\n按顺序读",
                 "stages":[{"name":"第一阶段 · 入门","goal":"建立兴趣",
                   "items":[{"bookId":1,"reason":"硬科幻代表"},{"bookId":2,"reason":"现实题材"}]}]}
                ```""";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 2, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(r.title()).isEqualTo("科幻入门");
        assertThat(r.description()).isEqualTo("从三体开始");
        assertThat(r.guide()).contains("按顺序读");
        assertThat(r.stages()).hasSize(1);
        assertThat(r.stages().get(0).getName()).isEqualTo("第一阶段 · 入门");
        assertThat(r.stages().get(0).getItems()).hasSize(2);
        assertThat(r.stages().get(0).getItems().get(0).getReason()).isEqualTo("硬科幻代表");
        assertThat(r.filteredCount()).isZero();
    }

    @Test
    @DisplayName("编造的 bookId 与书名被过滤，数量不足时从候选池补齐")
    void filtersHallucinatedBooksAndFillsFromCandidates() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"), candidate(2, "活着"), candidate(3, "理想国"));
        String raw = """
                {"title":"书单","stages":[{"name":"阶段一","items":[
                  {"bookId":1,"reason":"真实"},
                  {"bookId":999,"reason":"编造ID"},
                  {"title":"不存在的书","reason":"编造书名"}
                ]}]}""";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 3, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(itemCount(r.stages())).isEqualTo(3);
        assertThat(r.filteredCount()).isEqualTo(2);
        assertThat(r.stages().get(0).getItems().get(0).getBookId()).isEqualTo(1L);
        assertThat(r.stages().get(0).getItems().get(1).getBookId()).isEqualTo(2L);
        assertThat(r.stages().get(0).getItems().get(2).getBookId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("模型只回书名时，仅允许与候选池书名归一化精确匹配")
    void acceptsTitleOnlyWhenExactCandidateMatch() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"), candidate(2, "活着"));
        String raw = """
                {"stages":[{"name":"阶段一","items":[{"title":"《三体》","reason":"同名匹配"}]}]}""";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 1, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(r.stages().get(0).getItems()).hasSize(1);
        assertThat(r.stages().get(0).getItems().get(0).getBookId()).isEqualTo(1L);
        assertThat(r.filteredCount()).isZero();
    }

    @Test
    @DisplayName("候选池内同名书不做歧义匹配：只回书名被丢弃，另一本合法书保留并补齐")
    void ambiguousTitleIsRejected() {
        List<BookListCandidate> candidates = List.of(candidate(1, "同名书"), candidate(2, "同名书"));
        String raw = """
                {"stages":[{"name":"阶段一","items":[
                  {"bookId":1,"reason":"真实"},
                  {"title":"同名书","reason":"歧义"}
                ]}]}""";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 2, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        // 歧义书名被过滤，随后从候选补齐第二本
        assertThat(r.filteredCount()).isEqualTo(1);
        assertThat(itemCount(r.stages())).isEqualTo(2);
        assertThat(r.stages().get(0).getItems().get(0).getBookId()).isEqualTo(1L);
        assertThat(r.stages().get(0).getItems().get(1).getBookId()).isEqualTo(2L);
    }

    @Test
    @DisplayName("重复书目只保留首次出现，不重复计数过滤")
    void deduplicatesSameBook() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"), candidate(2, "活着"));
        String raw = """
                {"stages":[
                  {"name":"阶段一","items":[{"bookId":1,"reason":"第一次"}]},
                  {"name":"阶段二","items":[{"bookId":1,"reason":"重复"}]}
                ]}""";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 2, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(itemCount(r.stages())).isEqualTo(2);
        assertThat(r.stages().get(0).getItems().get(0).getReason()).isEqualTo("第一次");
        assertThat(r.filteredCount()).isZero();
    }

    @Test
    @DisplayName("超出目标数量截断，阶段数超上限合并到最后一个保留阶段")
    void trimsCountAndMergesExcessStages() {
        List<BookListCandidate> candidates = new ArrayList<>();
        for (long i = 1; i <= 5; i++) {
            candidates.add(candidate(i, "书" + i));
        }
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= 5; i++) {
            if (i > 1) items.append(',');
            items.append("{\"name\":\"阶段").append(i).append("\",\"items\":[{\"bookId\":")
                    .append(i).append(",\"reason\":\"理由\"}]}");
        }
        String raw = "{\"stages\":[" + items + "]}";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 5, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(itemCount(r.stages())).isEqualTo(5);
        assertThat(r.stages()).hasSize(4);
        assertThat(r.stages().get(3).getItems()).hasSize(2);
    }

    @Test
    @DisplayName("候选不足目标数时如实返回候选数量，不编造")
    void returnsAvailableWhenCandidatesInsufficient() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"));
        String raw = "{\"stages\":[{\"items\":[{\"bookId\":1,\"reason\":\"理由\"}]}]}";

        BookListDraftValidator.ValidationResult r = validator.validate(
                raw, mapOf(candidates), candidates, 6, "默认标题", "默认简介");

        assertThat(r).isNotNull();
        assertThat(itemCount(r.stages())).isEqualTo(1);
    }

    @Test
    @DisplayName("非法 JSON 或没有任何有效书目时返回 null，由调用方走兜底")
    void invalidOutputReturnsNull() {
        List<BookListCandidate> candidates = List.of(candidate(1, "三体"));
        assertThat(validator.validate("not json", mapOf(candidates), candidates, 2, "标题", "简介")).isNull();
        assertThat(validator.validate("{\"stages\":[{\"items\":[{\"bookId\":999}]}]}",
                mapOf(candidates), candidates, 2, "标题", "简介")).isNull();
        assertThat(validator.validate(null, mapOf(candidates), candidates, 2, "标题", "简介")).isNull();
    }
}
