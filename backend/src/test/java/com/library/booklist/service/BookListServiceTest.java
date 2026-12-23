package com.library.booklist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.booklist.dto.BookListAddItemsRequest;
import com.library.booklist.dto.BookListAddResultVo;
import com.library.booklist.dto.BookListCreateRequest;
import com.library.booklist.dto.BookListOrderRequest;
import com.library.booklist.dto.BookListStageOrderRequest;
import com.library.booklist.dto.BookListStageRequest;
import com.library.booklist.dto.BookListItemRequest;
import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import com.library.booklist.mapper.BookListMapper;
import com.library.borrow.entity.Borrow;
import com.library.borrow.service.BorrowService;
import com.library.common.BorrowStatus;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 书单核心服务单测：归属校验、添加去重/已读提示、下架拦截、排序冲突、空书单默认阶段。
 */
class BookListServiceTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER = 2L;
    private static final long LIST_ID = 10L;
    private static final long STAGE_ID = 50L;

    private BookListService service;
    private BookListMapper mapper;
    private BookListProgressService progressService;
    private BookService bookService;
    private BorrowService borrowService;

    @BeforeEach
    void setUp() {
        service = new BookListService();
        mapper = mock(BookListMapper.class);
        progressService = mock(BookListProgressService.class);
        bookService = mock(BookService.class);
        borrowService = mock(BorrowService.class);
        ReflectionTestUtils.setField(service, "bookListMapper", mapper);
        ReflectionTestUtils.setField(service, "progressService", progressService);
        ReflectionTestUtils.setField(service, "bookService", bookService);
        ReflectionTestUtils.setField(service, "borrowService", borrowService);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
    }

    private BookList ownedList() {
        BookList list = new BookList();
        list.setId(LIST_ID);
        list.setUserId(USER_ID);
        list.setTitle("我的书单");
        return list;
    }

    private BookListStage stage() {
        BookListStage stage = new BookListStage();
        stage.setId(STAGE_ID);
        stage.setBooklistId(LIST_ID);
        stage.setName("");
        stage.setGoal("");
        stage.setSortOrder(1);
        return stage;
    }

    private Book book(long id, int status) {
        Book b = new Book();
        b.setId(id);
        b.setTitle("书" + id);
        b.setAuthor("作者");
        b.setStatus(status);
        b.setAvailableCount(1);
        b.setTotalCount(2);
        return b;
    }

    private Borrow returned(long id, long bookId) {
        Borrow b = new Borrow();
        b.setId(id);
        b.setBookId(bookId);
        b.setStatus(BorrowStatus.RETURNED);
        return b;
    }

    @Test
    @DisplayName("非本人书单：按 404 处理，不泄露是否存在")
    void rejectsNonOwner() {
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());

        assertThatThrownBy(() -> service.detail(OTHER_USER, LIST_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    @DisplayName("批量添加：已在书单中的书跳过，新增中历史已读完的书返回提示")
    void addItemsSkipsExistingAndReportsAlreadyRead() {
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());
        BookListItem existing = new BookListItem();
        existing.setId(100L);
        existing.setBooklistId(LIST_ID);
        existing.setStageId(STAGE_ID);
        existing.setBookId(1L);
        existing.setSortOrder(1);
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(existing));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage()));
        when(bookService.getByIds(anyList())).thenReturn(List.of(book(1, 1), book(3, 1)));
        when(mapper.insertItemIgnore(any())).thenReturn(1);
        when(borrowService.listByUser(USER_ID)).thenReturn(List.of(returned(1L, 3L)));

        BookListAddItemsRequest req = new BookListAddItemsRequest();
        req.setBookIds(List.of(1L, 3L));
        BookListAddResultVo result = service.addItems(USER_ID, LIST_ID, req);

        assertThat(result.getAddedCount()).isEqualTo(1);
        assertThat(result.getSkippedBookIds()).containsExactly(1L);
        assertThat(result.getAlreadyReadBookIds()).containsExactly(3L);
        verify(mapper).touchUpdateTime(LIST_ID);
    }

    @Test
    @DisplayName("批量添加：下架图书被拒绝并指明书名")
    void addItemsRejectsOffShelfBook() {
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of());
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage()));
        when(bookService.getByIds(anyList())).thenReturn(List.of(book(3, 0)));

        BookListAddItemsRequest req = new BookListAddItemsRequest();
        req.setBookIds(List.of(3L));

        assertThatThrownBy(() -> service.addItems(USER_ID, LIST_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已下架");
        verify(mapper, never()).insertItemIgnore(any());
    }

    @Test
    @DisplayName("批量添加：传入 reason 时写入新增条目；超过单次上限时拒绝")
    void addItemsUsesReasonAndRejectsTooMany() {
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of());
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage()));
        when(bookService.getByIds(anyList())).thenReturn(List.of(book(5, 1)));
        when(mapper.insertItemIgnore(any())).thenReturn(1);
        when(borrowService.listByUser(USER_ID)).thenReturn(List.of());
        BookListAddItemsRequest req = new BookListAddItemsRequest();
        req.setBookIds(List.of(5L));
        req.setReason("  推荐理由  ");

        service.addItems(USER_ID, LIST_ID, req);

        ArgumentCaptor<BookListItem> captor = ArgumentCaptor.forClass(BookListItem.class);
        verify(mapper).insertItemIgnore(captor.capture());
        assertThat(captor.getValue().getReason()).isEqualTo("推荐理由");
        assertThat(captor.getValue().getStageId()).isEqualTo(STAGE_ID);

        BookListAddItemsRequest tooMany = new BookListAddItemsRequest();
        tooMany.setBookIds(java.util.stream.LongStream.rangeClosed(1, 21).boxed().toList());
        assertThatThrownBy(() -> service.addItems(USER_ID, LIST_ID, tooMany))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多添加");
    }

    @Test
    @DisplayName("排序：请求未覆盖全部条目时返回 409，不执行任何更新")
    void reorderRejectsMissingItems() {
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage()));
        BookListItem item = new BookListItem();
        item.setId(100L);
        item.setBooklistId(LIST_ID);
        item.setStageId(STAGE_ID);
        item.setBookId(1L);
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(item));

        BookListStageOrderRequest stageReq = new BookListStageOrderRequest();
        stageReq.setStageId(STAGE_ID);
        stageReq.setItemIds(List.of());
        BookListOrderRequest req = new BookListOrderRequest();
        req.setStages(List.of(stageReq));

        assertThatThrownBy(() -> service.reorder(USER_ID, LIST_ID, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);
        verify(mapper, never()).updateItemStageAndOrder(anyLong(), anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("创建书单：同一本书重复出现时拒绝")
    void createRejectsDuplicateBook() {
        BookListCreateRequest req = new BookListCreateRequest();
        req.setTitle("书单");
        BookListItemRequest item = new BookListItemRequest();
        item.setBookId(1L);
        BookListStageRequest stageReq = new BookListStageRequest();
        stageReq.setItems(List.of(item, item));
        req.setStages(List.of(stageReq));

        assertThatThrownBy(() -> service.create(USER_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("重复");
    }

    @Test
    @DisplayName("创建空书单：自动补一个默认阶段，不插入条目")
    void createEmptyListCreatesDefaultStage() {
        when(mapper.countByUserId(USER_ID)).thenReturn(0);
        doAnswer(inv -> {
            BookList list = inv.getArgument(0);
            list.setId(LIST_ID);
            return null;
        }).when(mapper).insert(any(BookList.class));
        when(mapper.selectById(LIST_ID)).thenReturn(ownedList());
        when(progressService.buildDetail(any())).thenReturn(null);

        BookListCreateRequest req = new BookListCreateRequest();
        req.setTitle("空书单");

        service.create(USER_ID, req);

        verify(mapper).insertStage(any(BookListStage.class));
        verify(mapper, never()).insertItemIgnore(any());
    }
}
