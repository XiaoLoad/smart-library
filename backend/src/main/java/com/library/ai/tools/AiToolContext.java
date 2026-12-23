package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.mapper.AnnouncementMapper;
import com.library.book.mapper.BookMapper;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.borrow.mapper.BorrowMapper;
import com.library.book.mapper.CategoryMapper;
import com.library.borrow.mapper.FineMapper;
import com.library.notify.mapper.NotificationMapper;
import com.library.user.mapper.UserMapper;
import com.library.recommend.service.RecommendService;
import com.library.ai.booklist.BookListAiService;
import com.library.booklist.service.BookListDraftService;
import com.library.booklist.service.BookListManageService;
import com.library.booklist.service.BookListService;
import com.library.ai.booksearch.BookSearchService;
import com.library.ai.analytics.AdminAnalyticsService;
import com.library.notify.service.NotificationService;
import com.library.ops.service.StatsService;
import com.library.book.service.CategoryService;
import com.library.borrow.service.BorrowService;
import com.library.ai.chat.AiService;

/**
 * AI 工具依赖上下文：每次对话由 {@link AiService} 组装一次，
 * 注入 {@link CommonTools} / {@link ReaderTools} / {@link AdminTools}。
 * <p>
 * 工具实例本身持有会话用户身份（userId/userType），上下文只持有无状态组件。
 */
public class AiToolContext {

    public final BorrowMapper borrowMapper;
    public final BookMapper bookMapper;
    public final FineMapper fineMapper;
    public final AnnouncementMapper announcementMapper;
    public final BorrowLimitMapper borrowLimitMapper;
    public final UserMapper userMapper;
    public final CategoryMapper categoryMapper;
    public final NotificationMapper notificationMapper;
    public final CategoryService categoryService;
    public final BorrowService borrowService;
    public final StatsService statsService;
    public final NotificationService notificationService;
    public final RecommendService recommendService;
    public final BookListAiService bookListAiService;
    public final BookSearchService bookSearchService;
    public final AdminAnalyticsService adminAnalyticsService;
    public final ObjectMapper objectMapper;
    public final BookListDraftService bookListDraftService;
    public final BookListService bookListService;
    public final BookListManageService bookListManageService;

    public AiToolContext(BorrowMapper borrowMapper,
                         BookMapper bookMapper,
                         FineMapper fineMapper,
                         AnnouncementMapper announcementMapper,
                         BorrowLimitMapper borrowLimitMapper,
                         UserMapper userMapper,
                         CategoryMapper categoryMapper,
                         NotificationMapper notificationMapper,
                         CategoryService categoryService,
                         BorrowService borrowService,
                         StatsService statsService,
                         NotificationService notificationService,
                         RecommendService recommendService,
                         BookListAiService bookListAiService,
                         BookSearchService bookSearchService,
                         AdminAnalyticsService adminAnalyticsService,
                         ObjectMapper objectMapper,
                         BookListDraftService bookListDraftService,
                         BookListService bookListService,
                         BookListManageService bookListManageService) {
        this.borrowMapper = borrowMapper;
        this.bookMapper = bookMapper;
        this.fineMapper = fineMapper;
        this.announcementMapper = announcementMapper;
        this.borrowLimitMapper = borrowLimitMapper;
        this.userMapper = userMapper;
        this.categoryMapper = categoryMapper;
        this.notificationMapper = notificationMapper;
        this.categoryService = categoryService;
        this.borrowService = borrowService;
        this.statsService = statsService;
        this.notificationService = notificationService;
        this.recommendService = recommendService;
        this.bookListAiService = bookListAiService;
        this.bookSearchService = bookSearchService;
        this.adminAnalyticsService = adminAnalyticsService;
        this.objectMapper = objectMapper;
        this.bookListDraftService = bookListDraftService;
        this.bookListService = bookListService;
        this.bookListManageService = bookListManageService;
    }
}
