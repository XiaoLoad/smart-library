package com.library.ai.booksearch;

import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.book.service.CategoryService;
import com.library.common.EnabledStatus;
import com.library.recommend.service.BookEmbeddingService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AI 图书检索单测：关键词多词匹配/实体兜底/过滤排序，语义召回/硬词锚点/降级。
 */
class BookSearchServiceTest {

    private static final Long CATEGORY_A = 10L;
    private static final Long CATEGORY_B = 11L;
    private static final Long CATEGORY_OTHER = 12L;

    private BookSearchService service;
    private BookService bookService;
    private CategoryService categoryService;
    private BookEmbeddingService bookEmbeddingService;

    @BeforeEach
    void setUp() {
        service = new BookSearchService();
        bookService = mock(BookService.class);
        categoryService = mock(CategoryService.class);
        bookEmbeddingService = mock(BookEmbeddingService.class);
        ReflectionTestUtils.setField(service, "bookService", bookService);
        ReflectionTestUtils.setField(service, "categoryService", categoryService);
        ReflectionTestUtils.setField(service, "bookEmbeddingService", bookEmbeddingService);
    }

    private static Book book(long id, String title, String author, String isbn, Long categoryId, int available) {
        Book b = new Book();
        b.setId(id);
        b.setTitle(title);
        b.setAuthor(author);
        b.setIsbn(isbn);
        b.setCategoryId(categoryId);
        b.setStatus(EnabledStatus.ENABLED);
        b.setAvailableCount(available);
        b.setTotalCount(Math.max(available, 1));
        b.setCreateTime(LocalDateTime.of(2026, 1, 1, 0, 0).plusDays(id));
        b.setPublisher("测试出版社");
        b.setDescription("简介");
        return b;
    }

    private static EmbeddingMatch<TextSegment> match(long bookId, double score) {
        TextSegment segment = TextSegment.from("图书" + bookId,
                Metadata.from(Map.of("bookId", String.valueOf(bookId))));
        return new EmbeddingMatch<>(score, String.valueOf(bookId), Embedding.from(new float[]{1f}), segment);
    }

    // ============ 关键词通道 ============

    @Test
    @DisplayName("多关键词按 AND 匹配：「余华 活着」只返回《活着》")
    void keywordMultiTermsRequireAll() {
        Book alive = book(1, "活着", "余华", "isbn1", 1L, 2);
        Book brother = book(2, "兄弟", "余华", "isbn2", 1L, 2);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(brother, alive));

        BookSearchResult r = service.searchByKeyword("余华 活着", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(alive);
        verifyNoInteractions(bookEmbeddingService);
    }

    @Test
    @DisplayName("「Python 入门」/「Python入门」命中标题跨词图书，不混入 Java/SQL 书")
    void keywordPythonEntryMatchesOnlyPythonBooks() {
        Book python = book(1, "Python编程：从入门到实践", "Eric", "isbn1", 1L, 1);
        Book java = book(2, "Java编程入门", "某", "isbn2", 1L, 1);
        Book sql = book(3, "SQL入门经典", "某", "isbn3", 1L, 1);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(java, sql, python));

        BookSearchResult spaced = service.searchByKeyword("Python 入门", null, null);
        BookSearchResult joined = service.searchByKeyword("Python入门", null, null);

        assertThat(spaced.total()).isEqualTo(1);
        assertThat(spaced.books()).containsExactly(python);
        assertThat(joined.total()).isEqualTo(1);
        assertThat(joined.books()).containsExactly(python);
    }

    @Test
    @DisplayName("英文词按词边界匹配：Java 不命中 JavaScript")
    void keywordAsciiTermUsesWordBoundary() {
        Book java = book(1, "Java编程思想", "某", "isbn1", 1L, 1);
        Book js = book(2, "JavaScript高级程序设计", "某", "isbn2", 1L, 1);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(java, js));

        BookSearchResult r = service.searchByKeyword("Java", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(java);
    }

    @Test
    @DisplayName("简介字段参与关键词匹配：机器学习命中简介相关书，标题命中排在简介命中前")
    void keywordMatchesDescriptionField() {
        Book titleMatch = book(1, "机器学习实战", "Peter", "isbn1", 1L, 1);
        Book descMatch = book(2, "统计学习方法", "李航", "isbn2", 1L, 1);
        descMatch.setDescription("机器学习经典教材");
        Book unrelated = book(3, "Java开发实战", "某", "isbn3", 1L, 1);
        unrelated.setDescription("深入学习Java开发");
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(descMatch, unrelated, titleMatch));

        BookSearchResult r = service.searchByKeyword("机器学习", null, null);

        assertThat(r.total()).isEqualTo(2);
        assertThat(r.books()).extracting(Book::getTitle).containsExactly("机器学习实战", "统计学习方法");
    }

    @Test
    @DisplayName("整句问作者兜底：整句包含作者名时返回该作者全部图书")
    void keywordFullSentenceFallsBackToEntity() {
        Book b1 = book(1, "三体", "刘慈欣", "9787536692930", 1L, 2);
        Book b2 = book(2, "球状闪电", "刘慈欣", "9787536692931", 1L, 2);
        Book b3 = book(3, "超新星纪元", "刘慈欣 著", "9787536692932", 1L, 2);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(b1, b2, b3));

        BookSearchResult r = service.searchByKeyword("馆内有哪些刘慈欣的图书", null, null);

        assertThat(r.total()).isEqualTo(3);
        assertThat(r.books()).extracting(Book::getTitle)
                .containsExactlyInAnyOrder("三体", "球状闪电", "超新星纪元");
    }

    @Test
    @DisplayName("精确书名优先于部分包含，即使精确书更早入库")
    void keywordExactTitleRanksFirst() {
        Book exact = book(1, "三体", "刘慈欣", "isbn1", 1L, 2);
        Book sequel = book(2, "三体II", "刘慈欣", "isbn2", 1L, 2);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(sequel, exact));

        BookSearchResult r = service.searchByKeyword("三体", null, null);

        assertThat(r.books()).extracting(Book::getTitle).containsExactly("三体", "三体II");
    }

    @Test
    @DisplayName("关键词过滤：分类含子分类、仅可借、过滤下架")
    void keywordFiltersCategoryAvailableAndDisabled() {
        List<Long> categoryIds = List.of(CATEGORY_A, CATEGORY_B);
        when(categoryService.collectDescendantIds(CATEGORY_A)).thenReturn(categoryIds);
        Book eligible = book(1, "Python编程", "某", "isbn1", CATEGORY_B, 1);
        Book outCategory = book(2, "Python入门", "某", "isbn2", CATEGORY_OTHER, 1);
        Book unavailable = book(3, "Python实战", "某", "isbn3", CATEGORY_A, 0);
        Book disabled = book(4, "Python进阶", "某", "isbn4", CATEGORY_A, 1);
        disabled.setStatus(0);
        when(bookService.listOnShelf(eq(categoryIds)))
                .thenReturn(List.of(eligible, outCategory, unavailable, disabled));

        BookSearchResult r = service.searchByKeyword("Python", CATEGORY_A, true);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(eligible);
    }

    @Test
    @DisplayName("非法分类 ID 解析为空时返回空，不退化成全馆检索")
    void keywordInvalidCategoryReturnsEmpty() {
        when(categoryService.collectDescendantIds(99L)).thenReturn(List.of());

        BookSearchResult r = service.searchByKeyword("三体", 99L, null);

        assertThat(r.books()).isEmpty();
        assertThat(r.total()).isZero();
        verifyNoInteractions(bookService, bookEmbeddingService);
    }

    @Test
    @DisplayName("无关键词返回最新在架图书：过滤可借并截断 15 条")
    void keywordBlankReturnsLatest() {
        List<Book> books = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            books.add(book(i, "书" + i, "作者", "isbn" + i, 1L, i <= 2 ? 0 : 1));
        }
        when(bookService.listOnShelf(isNull())).thenReturn(books);

        BookSearchResult r = service.searchByKeyword("   ", null, true);

        assertThat(r.total()).isEqualTo(18);
        assertThat(r.books()).hasSize(15);
        assertThat(r.books().get(0).getId()).isEqualTo(3L);
        verifyNoInteractions(bookEmbeddingService);
    }

    @Test
    @DisplayName("关键词中的 %/_ 按字面匹配，不当作通配符")
    void keywordWildcardsAreLiteral() {
        Book literal = book(1, "100%_计划实战", "某", "isbn1", 1L, 1);
        Book wider = book(2, "1000计划", "某", "isbn2", 1L, 1);
        when(bookService.listOnShelf(isNull())).thenReturn(List.of(literal, wider));

        BookSearchResult r = service.searchByKeyword("100%_计划", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(literal);
    }

    // ============ 语义通道 ============

    @Test
    @DisplayName("语义检索：按相似度降序返回并过滤分类、可借、下架")
    void semanticSearchRanksAndFilters() {
        Book b1 = book(1, "三体", "刘慈欣", "isbn1", CATEGORY_A, 2);
        Book b2 = book(2, "球状闪电", "刘慈欣", "isbn2", CATEGORY_A, 2);
        Book unavailable = book(3, "超新星纪元", "刘慈欣", "isbn3", CATEGORY_A, 0);
        Book outCategory = book(4, "基地", "阿西莫夫", "isbn4", CATEGORY_OTHER, 2);
        Book disabled = book(5, "银河帝国", "阿西莫夫", "isbn5", CATEGORY_A, 2);
        disabled.setStatus(0);
        when(categoryService.collectDescendantIds(CATEGORY_A)).thenReturn(List.of(CATEGORY_A));
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(eq("类似三体的硬科幻"), anyInt()))
                .thenReturn(List.of(match(2, 0.82), match(1, 0.65), match(3, 0.9), match(4, 0.95), match(5, 0.99)));
        when(bookService.getByIds(any())).thenReturn(List.of(b1, b2, unavailable, outCategory, disabled));

        BookSearchResult r = service.searchSemantic("类似三体的硬科幻", CATEGORY_A, true);

        assertThat(r.total()).isEqualTo(2);
        assertThat(r.books()).extracting(Book::getId).containsExactly(2L, 1L);
    }

    @Test
    @DisplayName("语义硬词锚点：Python 查询过滤掉 Java/SQL 等跨技术栈语义候选")
    void semanticHardAnchorsFilterCrossTechBooks() {
        Book python = book(1, "Python编程：从入门到实践", "Eric", "isbn1", 1L, 1);
        python.setDescription("Python 入门教程");
        Book java = book(2, "Java编程入门", "某", "isbn2", 1L, 1);
        java.setDescription("Java 语言教程");
        Book sql = book(3, "SQL入门经典", "某", "isbn3", 1L, 1);
        sql.setDescription("SQL 查询教程");
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(eq("Python 入门"), anyInt()))
                .thenReturn(List.of(match(2, 0.9), match(3, 0.85), match(1, 0.7)));
        when(bookService.getByIds(any())).thenReturn(List.of(python, java, sql));

        BookSearchResult r = service.searchSemantic("Python 入门", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(python);
    }

    @Test
    @DisplayName("中文主题描述按二元组覆盖率约束：人工智能伦理只保留相关语义候选")
    void semanticChineseThemeUsesBigramAnchors() {
        Book b1 = book(1, "未来简史", "尤瓦尔", "isbn1", 1L, 1);
        b1.setDescription("探讨人工智能与人类伦理");
        Book b2 = book(2, "生命3.0", "泰格马克", "isbn2", 1L, 1);
        b2.setDescription("人工智能时代的伦理思考");
        Book unrelated = book(3, "Java开发实战", "某", "isbn3", 1L, 1);
        unrelated.setDescription("深入学习Java开发");
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(eq("讲人工智能伦理的书"), anyInt()))
                .thenReturn(List.of(match(2, 0.8), match(3, 0.85), match(1, 0.7)));
        when(bookService.getByIds(any())).thenReturn(List.of(b1, b2, unrelated));

        BookSearchResult r = service.searchSemantic("讲人工智能伦理的书", null, null);

        assertThat(r.total()).isEqualTo(2);
        assertThat(r.books()).extracting(Book::getId).containsExactly(2L, 1L);
    }

    @Test
    @DisplayName("中文主题约束：「我想看机器学习类的相关图书」过滤 51 单片机、Java 等无关语义候选")
    void semanticChineseTopicFiltersUnrelatedNeighbors() {
        Book ml = book(1, "机器学习实战", "Peter", "isbn1", 1L, 1);
        ml.setDescription("机器学习入门与算法实践");
        Book mcu = book(2, "51单片机C语言教程", "某", "isbn2", 1L, 1);
        mcu.setDescription("适合初学者学习单片机与机器人制作");
        Book java = book(3, "Java开发实战", "某", "isbn3", 1L, 1);
        java.setDescription("深入学习Java开发");
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(eq("我想看机器学习类的相关图书"), anyInt()))
                .thenReturn(List.of(match(2, 0.9), match(3, 0.85), match(1, 0.7)));
        when(bookService.getByIds(any())).thenReturn(List.of(ml, mcu, java));

        BookSearchResult r = service.searchSemantic("我想看机器学习类的相关图书", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(ml);
    }

    @Test
    @DisplayName("语义索引未就绪或召回异常：返回空结果不抛错")
    void semanticDegradesWhenUnavailable() {
        when(bookEmbeddingService.isReady()).thenReturn(false);

        BookSearchResult notReady = service.searchSemantic("讲人工智能伦理的书", null, null);

        assertThat(notReady.books()).isEmpty();
        assertThat(service.semanticReady()).isFalse();
        verify(bookEmbeddingService, never()).search(anyString(), anyInt());

        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(anyString(), anyInt())).thenThrow(new IllegalStateException("模型异常"));
        BookSearchResult failed = service.searchSemantic("讲人工智能伦理的书", null, null);
        assertThat(failed.books()).isEmpty();
        assertThat(failed.total()).isZero();
    }

    @Test
    @DisplayName("语义检索边界：空描述与非法分类直接返回空，超长描述截断后送入模型")
    void semanticBoundaryCases() {
        BookSearchResult blank = service.searchSemantic("   ", null, null);
        assertThat(blank.books()).isEmpty();

        when(categoryService.collectDescendantIds(99L)).thenReturn(List.of());
        BookSearchResult invalidCategory = service.searchSemantic("硬科幻", 99L, null);
        assertThat(invalidCategory.books()).isEmpty();
        verifyNoInteractions(bookEmbeddingService);

        String longDescription = "科幻".repeat(100);
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(anyString(), anyInt())).thenReturn(List.of());
        service.searchSemantic(longDescription, null, null);
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(bookEmbeddingService).search(captor.capture(), anyInt());
        assertThat(captor.getValue()).hasSize(120);
    }

    @Test
    @DisplayName("语义重复候选去重保留最高分，非法元数据跳过")
    void semanticDedupAndMalformedMatches() {
        Book b1 = book(1, "三体", "刘慈欣", "isbn1", 1L, 1);
        TextSegment badSegment = TextSegment.from("坏数据", Metadata.from(Map.of("bookId", "not-a-number")));
        EmbeddingMatch<TextSegment> malformed =
                new EmbeddingMatch<>(0.9, "bad", Embedding.from(new float[]{1f}), badSegment);
        when(bookEmbeddingService.isReady()).thenReturn(true);
        when(bookEmbeddingService.search(anyString(), anyInt()))
                .thenReturn(List.of(match(1, 0.6), match(1, 0.85), malformed));
        when(bookService.getByIds(any())).thenReturn(List.of(b1));

        BookSearchResult r = service.searchSemantic("类似三体", null, null);

        assertThat(r.total()).isEqualTo(1);
        assertThat(r.books()).containsExactly(b1);
    }
}
