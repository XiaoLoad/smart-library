package com.library.ai.booklist;

import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.recommend.service.BookEmbeddingService;
import com.library.recommend.service.RecommendService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 调整书单候选召回单测：当前草稿书目优先保留（仍在架才保留，已读也可保留），
 * 已下架旧书跳过，按调整要求召回的新候选并入池。
 */
class BookListCandidateServiceAdjustTest {

    private static final long USER_ID = 7L;

    private BookListCandidateService service;
    private RecommendService recommendService;
    private BookEmbeddingService bookEmbeddingService;
    private BookService bookService;

    @BeforeEach
    void setUp() {
        service = new BookListCandidateService();
        recommendService = mock(RecommendService.class);
        bookEmbeddingService = mock(BookEmbeddingService.class);
        bookService = mock(BookService.class);
        ReflectionTestUtils.setField(service, "recommendService", recommendService);
        ReflectionTestUtils.setField(service, "bookEmbeddingService", bookEmbeddingService);
        ReflectionTestUtils.setField(service, "bookService", bookService);
    }

    private Book book(long id, int status) {
        Book b = new Book();
        b.setId(id);
        b.setTitle("书" + id);
        b.setAuthor("作者" + id);
        b.setStatus(status);
        b.setAvailableCount(2);
        b.setTotalCount(3);
        b.setDescription("简介" + id);
        return b;
    }

    @Test
    @DisplayName("调整候选：保留在架原书（含已读）、跳过下架旧书，并合并调整要求召回的新候选")
    void recallForAdjustKeepsShelfBooksAndAddsRecalled() {
        Map<Long, Book> books = new HashMap<>();
        books.put(1L, book(1L, 1));
        books.put(2L, book(2L, 0));
        books.put(3L, book(3L, 1));
        when(bookService.getByIds(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.stream().map(books::get).filter(b -> b != null).toList();
        });
        when(bookEmbeddingService.search(anyString(), anyInt())).thenReturn(List.of());
        when(bookService.searchOnShelf(anyString(), anyInt())).thenReturn(List.of());
        when(recommendService.recommendForUser(eq(USER_ID), anyInt()))
                .thenReturn(List.of(Map.of("bookId", 3L, "reason", "热门推荐")));

        List<BookListCandidate> result = service.recallForAdjust(USER_ID,
                List.of(1L, 2L), Map.of(1L, "原推荐理由"), "换一批入门书",
                null, false, Set.of(1L), List.of(1L), 4);

        assertThat(result).extracting(BookListCandidate::bookId).containsExactly(1L, 3L);
        assertThat(result.get(0).reason()).isEqualTo("原推荐理由");
        assertThat(result.get(0).alreadyRead()).isTrue();
        assertThat(result.get(1).reason()).contains("热门推荐");
        assertThat(result.get(1).alreadyRead()).isFalse();
        assertThat(result).allSatisfy(c -> assertThat(c.reason()).doesNotContain("换一批入门书"));
    }

    @Test
    @DisplayName("纯数量调整：按原主题召回新候选，不拿「增加至12本」这种数量句做语义检索")
    void countOnlyInstructionRecallsByOriginalTheme() {
        Map<Long, Book> books = new HashMap<>();
        books.put(1L, book(1L, 1));
        books.put(5L, book(5L, 1));
        when(bookService.getByIds(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.stream().map(books::get).filter(b -> b != null).toList();
        });
        when(bookEmbeddingService.search(anyString(), anyInt())).thenReturn(List.of());
        when(bookService.searchOnShelf(anyString(), anyInt())).thenReturn(List.of());
        when(recommendService.recommendForUser(eq(USER_ID), anyInt()))
                .thenReturn(List.of(Map.of("bookId", 5L, "reason", "延伸推荐")));

        List<BookListCandidate> result = service.recallForAdjust(USER_ID,
                List.of(1L), Map.of(1L, "原理由"), "增加至12本",
                "物理与宇宙", false, Set.of(), List.of(), 12);

        assertThat(result).extracting(BookListCandidate::bookId).containsExactly(1L, 5L);
        verify(bookEmbeddingService).search(eq("物理与宇宙"), anyInt());
        verify(bookEmbeddingService, never()).search(eq("增加至12本"), anyInt());
    }

    @Test
    @DisplayName("局部调整先按原主题召回：不拿读者整句抱怨做语义检索，避免引入无关书与原始原话")
    void localAdjustmentPrefersOriginalThemeOverComplaintSentence() {
        String instruction = "第三阶段是不是不太相关啊，比如激光原理";
        Map<Long, Book> books = new HashMap<>();
        books.put(1L, book(1L, 1));
        List<Book> themeBooks = new ArrayList<>();
        for (long id = 100L; id < 124L; id++) {
            Book b = book(id, 1);
            books.put(id, b);
            themeBooks.add(b);
        }
        when(bookService.getByIds(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.stream().map(books::get).filter(b -> b != null).toList();
        });
        when(bookEmbeddingService.search(anyString(), anyInt())).thenReturn(List.of());
        when(bookService.searchOnShelf(eq("物理"), anyInt())).thenReturn(themeBooks);
        when(bookService.searchOnShelf(eq(instruction), anyInt())).thenReturn(List.of());

        List<BookListCandidate> result = service.recallForAdjust(USER_ID,
                List.of(1L), Map.of(1L, "原理由"), instruction,
                "物理", false, Set.of(), List.of(), 12);

        assertThat(result).hasSize(24);
        assertThat(result).allSatisfy(c -> assertThat(c.reason()).doesNotContain(instruction));
        verify(bookEmbeddingService, never()).search(eq(instruction), anyInt());
    }
}
