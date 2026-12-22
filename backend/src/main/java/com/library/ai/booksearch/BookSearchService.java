package com.library.ai.booksearch;

import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.book.service.CategoryService;
import com.library.common.EnabledStatus;
import com.library.recommend.service.BookEmbeddingService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * AI 馆藏图书检索服务，提供两条职责清晰的通道：
 * <ul>
 *   <li>{@link #searchByKeyword}：只做书名/作者/ISBN/简介词法检索，支持多个关键词按 AND 组合，
 *       以及整句包含完整书名/作者/ISBN 的兜底识别，不混入向量结果；</li>
 *   <li>{@link #searchSemantic}：只做向量语义召回，面向主题/类型/类似推荐等描述性诉求；
 *       若描述里出现 Python/Java/SQL 等英文数字硬词，要求候选的馆藏文本也包含这些硬词，
 *       防止语义聚类把跨语言/跨技术栈的书带进来。</li>
 * </ul>
 * 两条通道由模型按用户意图选择调用（queryBooks / semanticSearchBooks）。
 */
@Slf4j
@Service
public class BookSearchService {

    /** 最终返回的图书条数上限（与工具描述「最多返回 15 条」一致） */
    private static final int RESULT_LIMIT = 15;
    /** 语义召回候选池：大于最终条数，给分类/可借过滤与硬词锚点过滤留余量 */
    private static final int SEMANTIC_POOL = 30;
    /** 语义查询截断长度：避免把整段长对话喂给本地向量模型 */
    private static final int EMBEDDING_QUERY_MAX_LEN = 120;
    /** 单字查询不做语义召回，避免噪声 */
    private static final int MIN_SEMANTIC_QUERY_LEN = 2;
    /** 反向实体匹配的最小长度：过短的书名/作者名容易在整句里误命中 */
    private static final int MIN_ENTITY_LEN = 2;
    private static final int MIN_ISBN_ENTITY_LEN = 10;

    /** 关键词切分：空白、中英文标点与常见分隔符 */
    private static final Pattern TOKEN_SEPARATOR = Pattern.compile(
            "[\\s,，。.!！?？;；:：/|\\\\()（）\\[\\]【】《》<>\"'“”‘’、\\-]+");
    /** 中文与英文/数字相邻处切开：「Python入门」→ Python + 入门 */
    private static final Pattern ASCII_HAN_BOUNDARY = Pattern.compile(
            "(?<=[A-Za-z0-9])(?=[\\u4e00-\\u9fff])|(?<=[\\u4e00-\\u9fff])(?=[A-Za-z0-9])");
    private static final Pattern ASCII_TERM = Pattern.compile("^[a-z0-9+#._]+$");
    private static final Pattern HAN_CHUNK = Pattern.compile("^[\\u4e00-\\u9fff]+$");
    private static final Pattern AUTHOR_SPLIT = Pattern.compile("[,，、;；/\\s]+");
    /** 归一化查询：控制字符与连续空白折叠为单个空格 */
    private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\p{Cntrl}\\s\\u3000]+");
    /** 查询里常见虚词：整词剔除，避免「Python 的 入门」这类多词查询被虚词卡住 */
    private static final Set<String> STOP_TERMS = Set.of(
            "的", "了", "和", "与", "及", "或", "之", "在", "是", "我", "你", "他", "她", "它",
            "想", "看", "找", "要", "请", "帮", "哪些", "什么", "怎么", "如何", "一下", "一些", "几本", "推荐", "帮我");
    /** 语义描述里的问句/口头禅清洗：替换为空格后再按主题词做二元组锚点 */
    private static final Pattern SEMANTIC_FILLERS = Pattern.compile(
            "我想看|想看|想读|想找|我要看|我要找|帮我找|帮我推荐|推荐一些|推荐几本|推荐一下|推荐点|"
                    + "有没有|有哪些|哪些|什么|怎么|如何|帮我|请问|适合|看的|读的|类的|相关|有关|关于|"
                    + "一下|一些|几本|这本|那本|一本|(?<![\\u4e00-\\u9fff])讲|的");
    private static final Pattern TRAILING_BOOK_WORD = Pattern.compile("(图书|书籍|书本|书)$");
    /** 相似/同类诉求：用户找的是「像某本书/某种风格」的延伸书，不强制馆藏文本出现原查询词 */
    private static final Pattern SIMILARITY_INTENT = Pattern.compile(
            "类似|相似|同类型|同类|风格|差不多|接近|堪比|就像|好像|像.*一样|这个类型|这种类型|这类型|这类书|这种书|那种类型|那样的",
            Pattern.CASE_INSENSITIVE);

    /** 关键词通道评分：多词全命中时 0.6 + 命中标题的词项占比 * 0.2；精确书名/ISBN 为 1.0 */
    private static final double SCORE_EXACT_MATCH = 1.0;
    private static final double SCORE_TERM_BASE = 0.6;
    private static final double SCORE_TERM_TITLE_SPAN = 0.2;
    /** 反向实体：整句里出现完整书名/ISBN/作者名 */
    private static final double SCORE_ENTITY_TITLE_OR_ISBN = 1.0;
    private static final double SCORE_ENTITY_AUTHOR = 0.9;
    /** 中文主题描述的二元组覆盖率门槛：机器学习=3 组需全中，人工智能伦理=5 组需中 4 组 */
    private static final double SEMANTIC_BIGRAM_COVERAGE = 0.7;

    @Autowired
    private BookService bookService;
    @Autowired
    private CategoryService categoryService;
    @Autowired
    private BookEmbeddingService bookEmbeddingService;

    /** 语义索引是否就绪（未就绪时由语义工具提示模型改用关键词工具） */
    public boolean semanticReady() {
        return bookEmbeddingService.isReady();
    }

    /**
     * 关键词精确检索：书名/作者/ISBN 多词 AND 匹配，外加整句包含完整实体名的兜底。
     * 无关键词时保持原 queryBooks 行为：按入库倒序返回最新在架图书。
     *
     * @param keyword       关键词；多个词用空格或标点分隔，如「余华 活着」「Python 入门」
     * @param categoryId    分类 ID（自动包含全部子分类），可空
     * @param availableOnly 是否只看可借数量大于 0 的图书
     */
    public BookSearchResult searchByKeyword(String keyword, Long categoryId, Boolean availableOnly) {
        String query = normalizeQuery(keyword);
        boolean onlyAvailable = Boolean.TRUE.equals(availableOnly);
        List<Long> categoryIds = resolveCategoryIds(categoryId);
        if (categoryIds != null && categoryIds.isEmpty()) {
            return empty();
        }
        List<Book> active = bookService.listOnShelf(categoryIds);
        if (query == null) {
            List<Book> eligible = filterEligible(active, categoryIds, onlyAvailable);
            return new BookSearchResult(eligible.stream().limit(RESULT_LIMIT).toList(), eligible.size());
        }
        List<Book> eligible = filterEligible(active, categoryIds, onlyAvailable);
        if (eligible.isEmpty()) {
            return empty();
        }
        String q = query.toLowerCase(Locale.ROOT);
        List<TermMatcher> terms = buildTerms(q);
        List<ScoredBook> hits = new ArrayList<>();
        if (!terms.isEmpty()) {
            for (Book book : eligible) {
                double score = termScore(book, q, terms);
                if (score > 0) {
                    hits.add(new ScoredBook(book, score));
                }
            }
        }
        // 整句提问兜底（如模型仍把「馆内有哪些刘慈欣的图书」整句传入）：词法无命中时识别完整书名/作者/ISBN
        if (hits.isEmpty()) {
            for (Book book : eligible) {
                double score = entityScore(book, q);
                if (score > 0) {
                    hits.add(new ScoredBook(book, score));
                }
            }
        }
        return toResult(hits);
    }

    /**
     * 语义主题检索：只走向量召回，不混入关键词硬过滤结果。
     * 描述中含有英文/数字硬词时，候选的馆藏文本必须全部包含这些硬词，避免跨技术栈误召回。
     *
     * @param description   用户主题/类型/氛围的完整自然语言描述
     * @param categoryId    分类 ID（自动包含全部子分类），可空
     * @param availableOnly 是否只看可借数量大于 0 的图书
     */
    public BookSearchResult searchSemantic(String description, Long categoryId, Boolean availableOnly) {
        String query = normalizeQuery(description);
        if (query == null || query.length() < MIN_SEMANTIC_QUERY_LEN) {
            return empty();
        }
        List<Long> categoryIds = resolveCategoryIds(categoryId);
        if (categoryIds != null && categoryIds.isEmpty()) {
            return empty();
        }
        if (!bookEmbeddingService.isReady()) {
            return empty();
        }
        List<EmbeddingMatch<TextSegment>> matches;
        try {
            matches = bookEmbeddingService.search(truncate(query, EMBEDDING_QUERY_MAX_LEN), SEMANTIC_POOL);
        } catch (RuntimeException e) {
            log.warn("[AI检索] 语义召回失败：{}", e.getMessage());
            return empty();
        }
        if (matches == null || matches.isEmpty()) {
            return empty();
        }
        Map<Long, Double> matchScores = new LinkedHashMap<>();
        for (EmbeddingMatch<TextSegment> match : matches) {
            if (match == null) {
                continue;
            }
            Long id = parseBookId(match);
            if (id == null || match.score() == null) {
                continue;
            }
            matchScores.merge(id, match.score(), Math::max);
        }
        if (matchScores.isEmpty()) {
            return empty();
        }
        boolean onlyAvailable = Boolean.TRUE.equals(availableOnly);
        SemanticAnchors anchors = buildSemanticAnchors(query);
        Map<Long, Book> byId = booksById(bookService.getByIds(matchScores.keySet()));
        List<ScoredBook> hits = new ArrayList<>();
        for (Map.Entry<Long, Double> entry : matchScores.entrySet()) {
            Book book = byId.get(entry.getKey());
            if (!isEligible(book, categoryIds, onlyAvailable)) {
                continue;
            }
            if (!matchesSemanticAnchors(book, anchors)) {
                continue;
            }
            hits.add(new ScoredBook(book, entry.getValue()));
        }
        return toResult(hits);
    }

    /** 多词匹配：所有词都要命中（标题/作者/ISBN/简介任一字段），标题命中的词越多分越高 */
    private double termScore(Book book, String queryLower, List<TermMatcher> terms) {
        String title = lower(book.getTitle());
        String author = lower(book.getAuthor());
        String isbn = lower(book.getIsbn());
        String description = lower(book.getDescription());
        if (queryLower.equals(title.strip()) || queryLower.equals(isbn.strip())) {
            return SCORE_EXACT_MATCH;
        }
        int titleHits = 0;
        for (TermMatcher term : terms) {
            if (term.matches(title)) {
                titleHits++;
                continue;
            }
            if (!term.matches(author) && !term.matches(isbn) && !term.matches(description)) {
                return 0;
            }
        }
        return SCORE_TERM_BASE + SCORE_TERM_TITLE_SPAN * ((double) titleHits / terms.size());
    }

    /** 整句兜底：句子里完整包含书名/ISBN/作者名时给高分 */
    private double entityScore(Book book, String queryLower) {
        String title = lower(book.getTitle()).strip();
        if (title.length() >= MIN_ENTITY_LEN && queryLower.contains(title)) {
            return SCORE_ENTITY_TITLE_OR_ISBN;
        }
        String isbn = lower(book.getIsbn()).strip();
        if (isbn.length() >= MIN_ISBN_ENTITY_LEN && queryLower.contains(isbn)) {
            return SCORE_ENTITY_TITLE_OR_ISBN;
        }
        String author = book.getAuthor();
        if (author == null) {
            return 0;
        }
        for (String part : AUTHOR_SPLIT.split(author)) {
            String name = part.strip().toLowerCase(Locale.ROOT);
            if (name.length() >= MIN_ENTITY_LEN && queryLower.contains(name)) {
                return SCORE_ENTITY_AUTHOR;
            }
        }
        return 0;
    }

    /** 切词：按标点/空白以及中英文边界拆分，去重并剔除常见虚词 */
    private List<TermMatcher> buildTerms(String queryLower) {
        List<TermMatcher> terms = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : TOKEN_SEPARATOR.split(queryLower)) {
            for (String piece : ASCII_HAN_BOUNDARY.split(raw)) {
                String text = piece.strip();
                if (text.isEmpty() || STOP_TERMS.contains(text) || !seen.add(text)) {
                    continue;
                }
                Pattern pattern = ASCII_TERM.matcher(text).matches()
                        ? Pattern.compile("(?<![a-z])" + Pattern.quote(text) + "(?![a-z])")
                        : null;
                terms.add(new TermMatcher(text, pattern));
            }
        }
        return terms;
    }

    /**
     * 构造语义约束：
     * <ul>
     *   <li>「类似/同风格」等延伸推荐不限制馆藏文本，避免把相似但不同词的书过滤光；</li>
     *   <li>描述里有英文/数字硬词（Python、Java、SQL 等）时要求候选文本全部包含，防止跨技术栈误召回；</li>
     *   <li>纯中文主题（机器学习、人工智能伦理等）用清洗后的二元组覆盖率约束，过滤同属计算机聚类但无关的书。</li>
     * </ul>
     */
    private SemanticAnchors buildSemanticAnchors(String query) {
        String queryLower = query.toLowerCase(Locale.ROOT);
        if (SIMILARITY_INTENT.matcher(queryLower).find()) {
            return new SemanticAnchors(List.of(), List.of());
        }
        List<TermMatcher> hardAnchors = new ArrayList<>();
        for (TermMatcher term : buildTerms(queryLower)) {
            if (term.asciiPattern() != null) {
                hardAnchors.add(term);
            }
        }
        if (!hardAnchors.isEmpty()) {
            return new SemanticAnchors(hardAnchors, List.of());
        }
        return new SemanticAnchors(List.of(), buildChineseBigrams(queryLower));
    }

    /** 清洗问句壳后，把剩余中文主题拆成不重复的二元组（如「机器学习」→ 机器/器学/学习） */
    private List<String> buildChineseBigrams(String queryLower) {
        String cleaned = SEMANTIC_FILLERS.matcher(queryLower).replaceAll(" ").strip();
        cleaned = TRAILING_BOOK_WORD.matcher(cleaned).replaceAll(" ").strip();
        if (cleaned.isEmpty()) {
            return List.of();
        }
        List<String> bigrams = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : TOKEN_SEPARATOR.split(cleaned)) {
            for (String piece : ASCII_HAN_BOUNDARY.split(raw)) {
                String chunk = piece.strip();
                if (chunk.length() < MIN_ENTITY_LEN || !HAN_CHUNK.matcher(chunk).matches()) {
                    continue;
                }
                for (int i = 0; i + 1 < chunk.length(); i++) {
                    String bigram = chunk.substring(i, i + 2);
                    if (seen.add(bigram)) {
                        bigrams.add(bigram);
                    }
                }
            }
        }
        return bigrams;
    }

    private boolean matchesSemanticAnchors(Book book, SemanticAnchors anchors) {
        if (anchors.hardTerms().isEmpty() && anchors.chineseBigrams().isEmpty()) {
            return true;
        }
        String text = lower(String.join(" ",
                nullToEmpty(book.getTitle()), nullToEmpty(book.getAuthor()), nullToEmpty(book.getIsbn()),
                nullToEmpty(book.getPublisher()), nullToEmpty(book.getDescription())));
        if (!anchors.hardTerms().isEmpty()) {
            for (TermMatcher anchor : anchors.hardTerms()) {
                if (!anchor.matches(text)) {
                    return false;
                }
            }
            return true;
        }
        int matched = 0;
        for (String bigram : anchors.chineseBigrams()) {
            if (text.contains(bigram)) {
                matched++;
            }
        }
        return matched >= Math.ceil(anchors.chineseBigrams().size() * SEMANTIC_BIGRAM_COVERAGE);
    }

    private List<Book> filterEligible(List<Book> source, List<Long> categoryIds, boolean onlyAvailable) {
        List<Book> eligible = new ArrayList<>();
        if (source != null) {
            for (Book book : source) {
                if (isEligible(book, categoryIds, onlyAvailable)) {
                    eligible.add(book);
                }
            }
        }
        return eligible;
    }

    private Map<Long, Book> booksById(List<Book> books) {
        Map<Long, Book> byId = new HashMap<>();
        if (books != null) {
            for (Book book : books) {
                if (book != null && book.getId() != null) {
                    byId.put(book.getId(), book);
                }
            }
        }
        return byId;
    }

    private List<Long> resolveCategoryIds(Long categoryId) {
        if (categoryId == null) {
            return null;
        }
        List<Long> ids = categoryService.collectDescendantIds(categoryId);
        return ids == null ? List.of() : ids;
    }

    private String normalizeQuery(String keyword) {
        if (keyword == null) {
            return null;
        }
        String cleaned = CONTROL_OR_SPACE.matcher(keyword).replaceAll(" ").strip();
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** 截断语义查询；切点落在代理对中间时回退一位，避免产生孤立代理项 */
    private String truncate(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        int end = maxLen;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private boolean isEligible(Book book, List<Long> categoryIds, boolean onlyAvailable) {
        if (book == null || book.getId() == null) {
            return false;
        }
        if (book.getStatus() == null || book.getStatus() != EnabledStatus.ENABLED) {
            return false;
        }
        if (categoryIds != null
                && (book.getCategoryId() == null || !categoryIds.contains(book.getCategoryId()))) {
            return false;
        }
        return !onlyAvailable || (book.getAvailableCount() != null && book.getAvailableCount() > 0);
    }

    private Long parseBookId(EmbeddingMatch<TextSegment> match) {
        try {
            TextSegment segment = match.embedded();
            if (segment == null || segment.metadata() == null) {
                return null;
            }
            String raw = segment.metadata().getString("bookId");
            return raw == null ? null : Long.parseLong(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private BookSearchResult toResult(List<ScoredBook> hits) {
        if (hits.isEmpty()) {
            return empty();
        }
        hits.sort(this::compareRank);
        List<Book> top = hits.stream().limit(RESULT_LIMIT).map(ScoredBook::book).toList();
        return new BookSearchResult(top, hits.size());
    }

    private int compareRank(ScoredBook a, ScoredBook b) {
        int cmp = Double.compare(b.score(), a.score());
        if (cmp != 0) {
            return cmp;
        }
        cmp = compareTimeDesc(a.book().getCreateTime(), b.book().getCreateTime());
        if (cmp != 0) {
            return cmp;
        }
        return Long.compare(idOrMin(b.book().getId()), idOrMin(a.book().getId()));
    }

    private int compareTimeDesc(LocalDateTime a, LocalDateTime b) {
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        return b.compareTo(a);
    }

    private long idOrMin(Long id) {
        return id == null ? Long.MIN_VALUE : id;
    }

    private String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private BookSearchResult empty() {
        return new BookSearchResult(List.of(), 0);
    }

    private record TermMatcher(String text, Pattern asciiPattern) {
        boolean matches(String fieldLower) {
            if (fieldLower == null || fieldLower.isEmpty()) {
                return false;
            }
            return asciiPattern == null ? fieldLower.contains(text) : asciiPattern.matcher(fieldLower).find();
        }
    }

    private record ScoredBook(Book book, double score) {
    }

    private record SemanticAnchors(List<TermMatcher> hardTerms, List<String> chineseBigrams) {
    }
}
