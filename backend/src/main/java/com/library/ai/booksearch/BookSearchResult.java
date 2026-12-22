package com.library.ai.booksearch;

import com.library.book.entity.Book;

import java.util.List;

/**
 * AI 混合检索结果：books 为按相关度排序后的前 N 条，total 为合并过滤后的候选总数。
 */
public record BookSearchResult(List<Book> books, int total) {
}
