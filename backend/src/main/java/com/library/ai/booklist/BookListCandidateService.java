package com.library.ai.booklist;

import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.common.BookListLimits;
import com.library.common.EnabledStatus;
import com.library.recommend.service.BookEmbeddingService;
import com.library.recommend.service.RecommendService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AI 书单候选召回服务：只从馆藏在架图书中产生候选，供模型挑选与兜底编排。
 * <p>
 * 复用推荐引擎的三层能力：借阅共现 ItemCF、向量语义、画像/热门兜底；
 * 填写主题时优先主题语义与关键词召回，数量不足再用推荐候选补充。
 */
@Service
public class BookListCandidateService {

    private static final String DEFAULT_REASON = "馆藏精选";

    @Autowired
    private RecommendService recommendService;
    @Autowired
    private BookEmbeddingService bookEmbeddingService;
    @Autowired
    private BookService bookService;

    /**
     * 召回候选图书。
     *
     * @param userId         当前读者
     * @param theme          主题，可为 null
     * @param includeRead    是否允许已读过的图书
     * @param readBookIds    读者真实借阅过的图书 ID 集合
     * @param historyBookIds 读者真实借阅过的图书 ID（按最近借阅排序）
     * @param desiredCount   期望数量
     */
    public List<BookListCandidate> recall(Long userId, String theme, boolean includeRead,
                                          Set<Long> readBookIds, List<Long> historyBookIds, int desiredCount) {
        Map<Long, BookListCandidate> pool = new LinkedHashMap<>();
        if (theme != null) {
            // 主题模式：语义召回 + 关键词召回；不足期望数量时用协同过滤/画像候选补充
            addBooksByIds(semanticBookIds(theme), pool, readBookIds, includeRead,
                    "与「" + theme + "」主题相关");
            for (Book b : bookService.searchOnShelf(
                    BookListInputValidator.escapeLike(theme), BookListLimits.AI_CANDIDATE_POOL)) {
                addCandidate(b, pool, readBookIds, includeRead, "馆藏主题相关图书");
            }
            if (pool.size() < desiredCount) {
                addRecommendCandidates(userId, pool, readBookIds, includeRead, "延伸推荐：");
            }
        } else {
            addRecommendCandidates(userId, pool, readBookIds, includeRead, "");
        }
        if (includeRead && pool.size() < BookListLimits.AI_CANDIDATE_POOL) {
            addHistoryCandidates(historyBookIds, pool, readBookIds, "你曾借阅过，适合重温或深入阅读");
        }
        return pool.values().stream().limit(BookListLimits.AI_CANDIDATE_POOL).toList();
    }

    /** 读者真实借阅历史摘要（最近若干本，供提示词理解偏好） */
    public List<String> historySummary(List<Long> historyBookIds) {
        List<Long> limited = historyBookIds.stream().limit(BookListLimits.AI_HISTORY_SUMMARY_LIMIT).toList();
        Map<Long, Book> books = booksById(limited);
        List<String> lines = new ArrayList<>();
        for (Long id : limited) {
            Book b = books.get(id);
            if (b != null) {
                lines.add(BookListAiPromptBuilder.historyLine(b.getTitle(), b.getAuthor(), b.getDescription()));
            }
        }
        return lines;
    }

    /** 是否达到协同过滤门槛（由推荐引擎统一口径） */
    public boolean isCfEligible(int distinctReadBooks) {
        return recommendService.isCfEligible(distinctReadBooks);
    }

    private List<Long> semanticBookIds(String theme) {
        List<Long> ids = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> match : bookEmbeddingService.search(theme, BookListLimits.AI_CANDIDATE_POOL)) {
            Long id = matchBookId(match);
            if (id != null && !ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private Long matchBookId(EmbeddingMatch<TextSegment> match) {
        try {
            return Long.parseLong(match.embedded().metadata().getString("bookId"));
        } catch (Exception e) {
            return null;
        }
    }

    private void addRecommendCandidates(Long userId, Map<Long, BookListCandidate> pool,
                                        Set<Long> readBookIds, boolean includeRead, String prefix) {
        List<Map<String, Object>> items = recommendService.recommendForUser(userId, BookListLimits.AI_CANDIDATE_POOL);
        List<Long> ids = new ArrayList<>();
        Map<Long, String> reasons = new HashMap<>();
        for (Map<String, Object> item : items) {
            Long id = toLong(item.get("bookId"));
            if (id == null || ids.contains(id)) {
                continue;
            }
            ids.add(id);
            reasons.put(id, str(item.get("reason")));
        }
        Map<Long, Book> books = booksById(ids);
        for (Long id : ids) {
            String reason = reasons.get(id);
            String fullReason = reason == null || reason.isBlank() ? "符合你的阅读偏好" : prefix + reason;
            addCandidate(books.get(id), pool, readBookIds, includeRead, fullReason);
        }
    }

    private void addBooksByIds(List<Long> ids, Map<Long, BookListCandidate> pool, Set<Long> readBookIds,
                               boolean includeRead, String reason) {
        Map<Long, Book> books = booksById(ids);
        for (Long id : ids) {
            addCandidate(books.get(id), pool, readBookIds, includeRead, reason);
        }
    }

    private void addHistoryCandidates(List<Long> historyBookIds, Map<Long, BookListCandidate> pool,
                                      Set<Long> readBookIds, String reason) {
        List<Long> ids = historyBookIds.stream()
                .filter(id -> !pool.containsKey(id))
                .limit(BookListLimits.AI_CANDIDATE_POOL)
                .toList();
        addBooksByIds(ids, pool, readBookIds, true, reason);
    }

    /** 候选统一入口：只接受在架馆藏；默认排除已读图书；按 bookId 去重 */
    private void addCandidate(Book b, Map<Long, BookListCandidate> pool, Set<Long> readBookIds,
                              boolean includeRead, String reason) {
        if (b == null || b.getId() == null || b.getStatus() == null || b.getStatus() != EnabledStatus.ENABLED) {
            return;
        }
        boolean alreadyRead = readBookIds != null && readBookIds.contains(b.getId());
        if (alreadyRead && !includeRead) {
            return;
        }
        if (pool.containsKey(b.getId())) {
            return;
        }
        String finalReason = reason == null || reason.isBlank() ? DEFAULT_REASON : reason;
        pool.put(b.getId(), new BookListCandidate(
                b.getId(), b.getTitle(), b.getAuthor(), b.getCoverUrl(), b.getIsbn(), b.getLocation(),
                b.getAvailableCount(), b.getTotalCount(), b.getStatus(), b.getDescription(),
                finalReason, alreadyRead));
    }

    private Map<Long, Book> booksById(List<Long> ids) {
        Map<Long, Book> map = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return map;
        }
        for (Book b : bookService.getByIds(ids)) {
            map.put(b.getId(), b);
        }
        return map;
    }

    private Long toLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return value == null ? null : Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String str(Object value) {
        return value == null ? null : value.toString();
    }
}
