package com.library.booklist.service;

import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListOrderRequest;
import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import com.library.booklist.mapper.BookListMapper;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 已保存书单编辑服务单测：归属校验、部分字段更新、阶段修改、理由修改与移动顺序边界。
 */
class BookListManageServiceTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER = 2L;
    private static final long LIST_ID = 10L;
    private static final long STAGE_1 = 50L;
    private static final long STAGE_2 = 51L;

    private BookListManageService service;
    private BookListMapper mapper;
    private BookListProgressService progressService;
    private BookListService bookListService;

    @BeforeEach
    void setUp() {
        service = new BookListManageService();
        mapper = mock(BookListMapper.class);
        progressService = mock(BookListProgressService.class);
        bookListService = mock(BookListService.class);
        ReflectionTestUtils.setField(service, "bookListMapper", mapper);
        ReflectionTestUtils.setField(service, "progressService", progressService);
        ReflectionTestUtils.setField(service, "bookListService", bookListService);
    }

    private BookList list(Long userId) {
        BookList list = new BookList();
        list.setId(LIST_ID);
        list.setUserId(userId);
        list.setTitle("旧标题");
        list.setDescription("旧简介");
        list.setGuide("旧导读");
        return list;
    }

    private BookListStage stage(long id, String name, long listId) {
        BookListStage stage = new BookListStage();
        stage.setId(id);
        stage.setBooklistId(listId);
        stage.setName(name);
        stage.setGoal("旧目标");
        stage.setSortOrder(1);
        return stage;
    }

    private BookListItem item(long id, long stageId, long bookId, int sortOrder) {
        BookListItem item = new BookListItem();
        item.setId(id);
        item.setBooklistId(LIST_ID);
        item.setStageId(stageId);
        item.setBookId(bookId);
        item.setSortOrder(sortOrder);
        item.setReason("旧理由");
        return item;
    }

    @Test
    @DisplayName("部分更新：只传标题时简介与导读保持原值")
    void updatePartialKeepsUnchangedFields() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.updateInfo(any())).thenReturn(1);
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(progressService.buildDetail(any())).thenReturn(new BookListDetailVo());

        service.updatePartial(USER_ID, LIST_ID, "  新标题  ", null, null);

        ArgumentCaptor<BookList> captor = ArgumentCaptor.forClass(BookList.class);
        verify(mapper).updateInfo(captor.capture());
        assertThat(captor.getValue().getTitle()).isEqualTo("新标题");
        assertThat(captor.getValue().getDescription()).isEqualTo("旧简介");
        assertThat(captor.getValue().getGuide()).isEqualTo("旧导读");
    }

    @Test
    @DisplayName("部分更新：导读传空字符串表示清空")
    void updatePartialClearsGuideWithEmptyString() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.updateInfo(any())).thenReturn(1);
        when(progressService.buildDetail(any())).thenReturn(new BookListDetailVo());

        service.updatePartial(USER_ID, LIST_ID, null, null, "");

        ArgumentCaptor<BookList> captor = ArgumentCaptor.forClass(BookList.class);
        verify(mapper).updateInfo(captor.capture());
        assertThat(captor.getValue().getGuide()).isNull();
        assertThat(captor.getValue().getTitle()).isEqualTo("旧标题");
    }

    @Test
    @DisplayName("部分更新：非本人书单按 404 拒绝；空白标题/超长简介 400")
    void updatePartialRejectsInvalidInput() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(OTHER_USER));
        assertThatThrownBy(() -> service.updatePartial(USER_ID, LIST_ID, "标题", null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);

        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        assertThatThrownBy(() -> service.updatePartial(USER_ID, LIST_ID, "   ", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("标题不能为空");
        assertThatThrownBy(() -> service.updatePartial(USER_ID, LIST_ID, null, "x".repeat(201), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("简介");
        assertThatThrownBy(() -> service.updatePartial(USER_ID, LIST_ID, null, null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请提供要修改");
    }

    @Test
    @DisplayName("修改阶段：名称与目标更新并保留原顺序")
    void updateStageUpdatesNameAndGoal() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        BookListStage stage = stage(STAGE_1, "旧阶段", LIST_ID);
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage));
        when(mapper.updateStage(any())).thenReturn(1);
        when(progressService.buildDetail(any())).thenReturn(new BookListDetailVo());

        service.updateStage(USER_ID, LIST_ID, STAGE_1, " 新阶段 ", "新目标");

        ArgumentCaptor<BookListStage> captor = ArgumentCaptor.forClass(BookListStage.class);
        verify(mapper).updateStage(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("新阶段");
        assertThat(captor.getValue().getGoal()).isEqualTo("新目标");
        assertThat(captor.getValue().getSortOrder()).isEqualTo(1);
        verify(mapper).touchUpdateTime(LIST_ID);
    }

    @Test
    @DisplayName("修改阶段：不属于该书单返回 404；超长名称/控制字符 400")
    void updateStageRejectsForeignOrInvalidStage() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage(STAGE_1, "阶段", LIST_ID)));

        assertThatThrownBy(() -> service.updateStage(USER_ID, LIST_ID, STAGE_2, "新名", null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
        assertThatThrownBy(() -> service.updateStage(USER_ID, LIST_ID, STAGE_1, "x".repeat(41), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("阶段名称");
        assertThatThrownBy(() -> service.updateStage(USER_ID, LIST_ID, STAGE_1, "坏\n名字", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("控制字符");
    }

    @Test
    @DisplayName("修改条目理由：只更新理由并刷新更新时间，不重排")
    void updateItemReasonOnly() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage(STAGE_1, "阶段", LIST_ID)));
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(item(100L, STAGE_1, 1L, 1)));
        when(mapper.updateItemReason(100L, LIST_ID, "新理由")).thenReturn(1);
        when(progressService.buildDetail(any())).thenReturn(new BookListDetailVo());

        service.updateItem(USER_ID, LIST_ID, 100L, " 新理由 ", null, null);

        verify(mapper).updateItemReason(100L, LIST_ID, "新理由");
        verify(mapper).touchUpdateTime(LIST_ID);
        verify(bookListService, never()).reorder(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("移动条目：跨阶段按目标位置重排并复用 reorder，保留阶段名称")
    @SuppressWarnings("unchecked")
    void updateItemMovesAndReorders() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(
                stage(STAGE_1, "基础", LIST_ID), stage(STAGE_2, "进阶", LIST_ID)));
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(
                item(101L, STAGE_1, 1L, 1), item(102L, STAGE_1, 2L, 2), item(103L, STAGE_2, 3L, 1)));
        when(progressService.buildDetail(any())).thenReturn(new BookListDetailVo());

        service.updateItem(USER_ID, LIST_ID, 101L, null, STAGE_2, 1);

        ArgumentCaptor<BookListOrderRequest> captor = ArgumentCaptor.forClass(BookListOrderRequest.class);
        verify(bookListService).reorder(any(), any(), captor.capture());
        BookListOrderRequest req = captor.getValue();
        assertThat(req.getStages()).hasSize(2);
        assertThat(req.getStages().get(0).getItemIds()).containsExactly(102L);
        assertThat(req.getStages().get(1).getItemIds()).containsExactly(101L, 103L);
        assertThat(req.getStages().get(1).getName()).isEqualTo("进阶");
    }

    @Test
    @DisplayName("移动条目：位置越界、条目不属于该书单、非本人书单均被拒绝且不重排")
    void updateItemRejectsInvalidMove() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(
                stage(STAGE_1, "基础", LIST_ID), stage(STAGE_2, "进阶", LIST_ID)));
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(
                item(101L, STAGE_1, 1L, 1), item(102L, STAGE_1, 2L, 2)));

        assertThatThrownBy(() -> service.updateItem(USER_ID, LIST_ID, 101L, null, STAGE_2, 5))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("超出范围");
        assertThatThrownBy(() -> service.updateItem(USER_ID, LIST_ID, 999L, null, STAGE_2, 1))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
        verify(bookListService, never()).reorder(anyLong(), anyLong(), any());
        verify(mapper, never()).updateItemReason(anyLong(), anyLong(), any());

        when(mapper.selectById(LIST_ID)).thenReturn(list(OTHER_USER));
        assertThatThrownBy(() -> service.updateItem(USER_ID, LIST_ID, 101L, "理由", null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    @DisplayName("编辑条目：理由超长被拒绝")
    void updateItemRejectsTooLongReason() {
        when(mapper.selectById(LIST_ID)).thenReturn(list(USER_ID));
        when(mapper.selectStagesByListId(LIST_ID)).thenReturn(List.of(stage(STAGE_1, "阶段", LIST_ID)));
        when(mapper.selectItemsByListId(LIST_ID)).thenReturn(List.of(item(100L, STAGE_1, 1L, 1)));

        assertThatThrownBy(() -> service.updateItem(USER_ID, LIST_ID, 100L, "x".repeat(201), null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("推荐理由");
        verify(mapper, never()).updateItemStageAndOrder(anyLong(), anyLong(), anyLong(), anyInt());
    }
}
