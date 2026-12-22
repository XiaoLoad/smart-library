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
import java.util.regex.Pattern;

/**
 * AI 书单候选召回服务：只从馆藏在架图书中产生候选，供模型挑选与兜底编排。
 * <p>
 * 复用推荐引擎的三层能力：借阅共现 ItemCF、向量语义、画像/热门兜底；
 * 填写主题时优先主题语义与关键词召回，数量不足再用推荐候选补充。
 */
@Service
public class BookListCandidateService {

    private static final String DEFAULT_REASON = "馆藏精选";
    /** 调整需求召回的固定理由：不能把读者原话塞进推荐理由，否则模型会把它当书目介绍复述出去 */
    private static final String ADJUST_MATCH_REASON = "馆藏中与本次调整需求相关的候选";
    /** 明确要求更换主题/整体重选的表达（此时优先按调整要求召回，而不是原主题） */
    private static final Pattern TOPIC_SHIFT = Pattern.compile(
            "换成|改为|改成|换个主题|换主题|换一批|全部换|整体换|重新选|另一个主题|别的主题");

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

    /**
     * 对话调整草稿的候选池：当前草稿已有图书（按最新馆藏状态刷新，仍在架）优先保留，
     * 再按调整要求召回新候选，最后用原主题补充同主题替换项；总量不超过候选池上限。
     *
     * @param existingBookIds 当前草稿书目 ID（按阅读顺序）
     * @param existingReasons 当前草稿条目的推荐理由（保留原理由）
     * @param instruction     读者调整要求
     * @param originalTheme   原生成主题，可为 null
     */
    public List<BookListCandidate> recallForAdjust(Long userId, List<Long> existingBookIds,
                                                   Map<Long, String> existingReasons, String instruction,
                                                   String originalTheme, boolean includeRead,
                                                   Set<Long> readBookIds, List<Long> historyBookIds,
                                                   int targetCount) {
        Map<Long, BookListCandidate> pool = new LinkedHashMap<>();
        Map<Long, Book> existingBooks = booksById(existingBookIds == null ? List.of() : existingBookIds);
        if (existingBookIds != null) {
            for (Long id : existingBookIds) {
                if (id == null || pool.containsKey(id)) {
                    continue;
                }
                String reason = existingReasons == null ? null : existingReasons.get(id);
                // 已有书目允许是已读图书（草稿原本可能包含），是否读过的标记由馆藏借阅记录实时计算
                addCandidate(existingBooks.get(id), pool, readBookIds, true, reason);
            }
        }
        int desired = Math.max(targetCount, BookListLimits.AI_MIN_COUNT);
        if (BookListInputValidator.isCountOnlyInstruction(instruction)) {
            // 纯数量调整：沿用原主题召回（无主题时走推荐池），不能拿「增加至12本」做主题语义检索
            addRecalledCandidates(userId, originalTheme, includeRead, readBookIds, historyBookIds, desired, pool);
        } else if (originalTheme == null || originalTheme.isBlank()) {
            addInstructionCandidates(userId, instruction, includeRead, readBookIds, historyBookIds, desired, pool);
        } else if (isTopicShift(instruction)) {
            // 明确要求换主题：以调整要求为主召回，原主题候选补位
            addInstructionCandidates(userId, instruction, includeRead, readBookIds, historyBookIds, desired, pool);
            addRecalledCandidates(userId, originalTheme, includeRead, readBookIds, historyBookIds,
                    BookListLimits.AI_CANDIDATE_POOL, pool);
        } else {
            // 局部调整（换某本书、调整某阶段）：先用原主题召回同主题候选，避免拿读者整句抱怨做语义检索引入无关书
            addRecalledCandidates(userId, originalTheme, includeRead, readBookIds, historyBookIds, desired, pool);
            addInstructionCandidates(userId, instruction, includeRead, readBookIds, historyBookIds, desired, pool);
        }
        return pool.values().stream().limit(BookListLimits.AI_CANDIDATE_POOL).toList();
    }

    private boolean isTopicShift(String instruction) {
        return instruction != null && TOPIC_SHIFT.matcher(instruction).find();
    }

    /** 按主题召回一批候选并并入候选池；池满或重复书目跳过 */
    private void addRecalledCandidates(Long userId, String theme, boolean includeRead, Set<Long> readBookIds,
                                       List<Long> historyBookIds, int desiredCount,
                                       Map<Long, BookListCandidate> pool) {
        if (pool.size() >= BookListLimits.AI_CANDIDATE_POOL) {
            return;
        }
        mergeIntoPool(recall(userId, theme, includeRead, readBookIds, historyBookIds, desiredCount),
                includeRead, pool);
    }

    /** 按调整要求召回候选：推荐理由用固定中性文案，绝不拼接读者原话 */
    private void addInstructionCandidates(Long userId, String instruction, boolean includeRead,
                                          Set<Long> readBookIds, List<Long> historyBookIds,
                                          int desiredCount, Map<Long, BookListCandidate> pool) {
        if (pool.size() >= BookListLimits.AI_CANDIDATE_POOL) {
            return;
        }
        mergeIntoPool(recallForInstruction(userId, instruction, includeRead, readBookIds, historyBookIds,
                desiredCount), includeRead, pool);
    }

    private void mergeIntoPool(List<BookListCandidate> recalled, boolean includeRead,
                               Map<Long, BookListCandidate> pool) {
        for (BookListCandidate c : recalled) {
            if (pool.size() >= BookListLimits.AI_CANDIDATE_POOL) {
                break;
            }
            if (c == null || c.bookId() == null || pool.containsKey(c.bookId())) {
                continue;
            }
            if (!includeRead && c.alreadyRead()) {
                continue;
            }
            pool.put(c.bookId(), c);
        }
    }

    /** 按调整要求语义/关键词召回，理由统一中性文案；不把读者原话写入候选理由 */
    private List<BookListCandidate> recallForInstruction(Long userId, String instruction, boolean includeRead,
                                                         Set<Long> readBookIds, List<Long> historyBookIds,
                                                         int desiredCount) {
        Map<Long, BookListCandidate> pool = new LinkedHashMap<>();
        addBooksByIds(semanticBookIds(instruction), pool, readBookIds, includeRead, ADJUST_MATCH_REASON);
        if (instruction != null && !instruction.isBlank()) {
            for (Book b : bookService.searchOnShelf(
                    BookListInputValidator.escapeLike(instruction), BookListLimits.AI_CANDIDATE_POOL)) {
                addCandidate(b, pool, readBookIds, includeRead, ADJUST_MATCH_REASON);
            }
        }
        if (pool.size() < desiredCount) {
            addRecommendCandidates(userId, pool, readBookIds, includeRead, "延伸推荐：");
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
