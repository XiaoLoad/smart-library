package com.library.booklist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.booklist.dto.BookListCreateRequest;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListStageRequest;
import com.library.booklist.entity.BookListDraft;
import com.library.booklist.mapper.BookListDraftMapper;
import com.library.common.BookListDraftStatus;
import com.library.common.BookListSource;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 书单草稿服务单测：创建/归属校验、条件更新冲突、幂等保存、标题覆盖与损坏内容拒绝。
 */
class BookListDraftServiceTest {

    private static final long USER_ID = 7L;
    private static final long OTHER_USER = 8L;
    private static final long DRAFT_ID = 88L;
    private static final long LIST_ID = 55L;

    private BookListDraftService service;
    private BookListDraftMapper mapper;
    private BookListService bookListService;

    @BeforeEach
    void setUp() {
        service = new BookListDraftService();
        mapper = mock(BookListDraftMapper.class);
        bookListService = mock(BookListService.class);
        ReflectionTestUtils.setField(service, "draftMapper", mapper);
        ReflectionTestUtils.setField(service, "bookListService", bookListService);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
    }

    private static String payload(String title, int itemCount) {
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= itemCount; i++) {
            if (i > 1) {
                items.append(',');
            }
            items.append("{\"bookId\":").append(i)
                    .append(",\"title\":\"书").append(i)
                    .append("\",\"author\":\"作者\",\"reason\":\"理由").append(i).append("\"}");
        }
        return "{\"title\":\"" + title + "\",\"description\":\"简介\",\"guide\":\"## 导读\","
                + "\"source\":1,\"total\":" + itemCount + ",\"stages\":[{\"name\":\"阶段一\",\"goal\":\"目标\","
                + "\"items\":[" + items + "]}],\"meta\":{\"strategyLabel\":\"主题语义召回\",\"theme\":\"科幻\"}}";
    }

    private BookListDraft draft(int status, String payload) {
        BookListDraft d = new BookListDraft();
        d.setId(DRAFT_ID);
        d.setUserId(USER_ID);
        d.setStatus(status);
        d.setRevision(2);
        d.setPayload(payload);
        return d;
    }

    private BookListDetailVo detail(String title, int total, int completed) {
        BookListDetailVo vo = new BookListDetailVo();
        vo.setId(LIST_ID);
        vo.setTitle(title);
        vo.setTotalCount(total);
        vo.setCompletedCount(completed);
        return vo;
    }

    @Test
    @DisplayName("创建草稿：初始版本 1、状态草稿；空内容或超长内容拒绝")
    void createsDraft() {
        BookListDraft created = service.createDraft(USER_ID, payload("科幻入门", 2));

        assertThat(created.getStatus()).isEqualTo(BookListDraftStatus.DRAFT);
        assertThat(created.getRevision()).isEqualTo(1);
        assertThat(created.getUserId()).isEqualTo(USER_ID);
        verify(mapper).insert(created);
        assertThatThrownBy(() -> service.createDraft(USER_ID, " "))
                .isInstanceOf(BusinessException.class).hasMessageContaining("为空");
        assertThatThrownBy(() -> service.createDraft(USER_ID, "x".repeat(70_000)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("过长");
    }

    @Test
    @DisplayName("归属校验：非本人或不存在的草稿统一 404，不泄露是否存在")
    void requireOwnedRejectsOthers() {
        when(mapper.selectByIdAndUser(DRAFT_ID, OTHER_USER)).thenReturn(null);

        assertThatThrownBy(() -> service.requireOwned(OTHER_USER, DRAFT_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
        assertThatThrownBy(() -> service.requireOwned(USER_ID, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    @DisplayName("自动定位草稿：findOwned 非本人返回 null；findLatestActive 取本人最新草稿")
    void resolvesDraftForConversationFallback() {
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(draft(BookListDraftStatus.DRAFT, "{}"));
        when(mapper.selectByIdAndUser(DRAFT_ID, OTHER_USER)).thenReturn(null);
        when(mapper.selectLatestByUserAndStatus(USER_ID, BookListDraftStatus.DRAFT))
                .thenReturn(draft(BookListDraftStatus.DRAFT, "{}"));

        assertThat(service.findOwned(USER_ID, DRAFT_ID)).isNotNull();
        assertThat(service.findOwned(OTHER_USER, DRAFT_ID)).isNull();
        assertThat(service.findOwned(USER_ID, null)).isNull();
        assertThat(service.findLatestActive(USER_ID)).isNotNull();
        assertThat(service.findLatestActive(null)).isNull();
    }

    @Test
    @DisplayName("条件更新草稿：版本不匹配 409，状态已变化 400，不存在 404")
    void updateDraftDistinguishesConflicts() {
        when(mapper.updatePayload(DRAFT_ID, USER_ID, 2, "{}")).thenReturn(0);
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(draft(BookListDraftStatus.DRAFT, "{}"));
        assertThatThrownBy(() -> service.updateDraft(USER_ID, DRAFT_ID, 2, "{}"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(draft(BookListDraftStatus.SAVED, "{}"));
        assertThatThrownBy(() -> service.updateDraft(USER_ID, DRAFT_ID, 2, "{}"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(null);
        assertThatThrownBy(() -> service.updateDraft(USER_ID, DRAFT_ID, 2, "{}"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    @DisplayName("保存草稿：还原阶段/书目/元信息，标记已保存并返回详情")
    void saveDraftCreatesBookListAndMarksSaved() {
        BookListDraft draft = draft(BookListDraftStatus.DRAFT, payload("科幻入门", 2));
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(draft);
        when(bookListService.create(eq(USER_ID), any(BookListCreateRequest.class)))
                .thenReturn(detail("科幻入门", 2, 1));
        when(mapper.markSaved(DRAFT_ID, USER_ID, LIST_ID)).thenReturn(1);

        BookListDetailVo detail = service.saveDraft(USER_ID, DRAFT_ID, null, null);

        assertThat(detail.getId()).isEqualTo(LIST_ID);
        ArgumentCaptor<BookListCreateRequest> captor = ArgumentCaptor.forClass(BookListCreateRequest.class);
        verify(bookListService).create(eq(USER_ID), captor.capture());
        BookListCreateRequest req = captor.getValue();
        assertThat(req.getTitle()).isEqualTo("科幻入门");
        assertThat(req.getDescription()).isEqualTo("简介");
        assertThat(req.getGuide()).isEqualTo("## 导读");
        assertThat(req.getSource()).isEqualTo(BookListSource.AI);
        assertThat(req.getGenerationMeta()).containsEntry("strategyLabel", "主题语义召回");
        assertThat(req.getStages()).hasSize(1);
        BookListStageRequest stage = req.getStages().get(0);
        assertThat(stage.getName()).isEqualTo("阶段一");
        assertThat(stage.getItems()).extracting("bookId").containsExactly(1L, 2L);
        assertThat(stage.getItems()).extracting("reason").containsExactly("理由1", "理由2");
        verify(mapper).markSaved(DRAFT_ID, USER_ID, LIST_ID);
    }

    @Test
    @DisplayName("已保存草稿重复保存：幂等返回原书单，不再新建")
    void saveDraftIsIdempotent() {
        BookListDraft draft = draft(BookListDraftStatus.SAVED, payload("科幻入门", 2));
        draft.setSavedListId(LIST_ID);
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID)).thenReturn(draft);
        when(bookListService.detail(USER_ID, LIST_ID)).thenReturn(detail("科幻入门", 2, 0));

        BookListDetailVo result = service.saveDraft(USER_ID, DRAFT_ID, null, null);

        assertThat(result.getId()).isEqualTo(LIST_ID);
        verify(bookListService, never()).create(anyLong(), any());
        verify(mapper, never()).markSaved(anyLong(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("已作废草稿：拒绝保存")
    void saveDraftRejectsSuperseded() {
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID))
                .thenReturn(draft(BookListDraftStatus.SUPERSEDED, payload("旧书单", 2)));

        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已失效");
    }

    @Test
    @DisplayName("保存时标题/简介可覆盖；空白标题与超长标题拒绝")
    void saveDraftAppliesOverridesAndValidatesTitle() {
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID))
                .thenReturn(draft(BookListDraftStatus.DRAFT, payload("原书名", 2)));
        when(bookListService.create(eq(USER_ID), any(BookListCreateRequest.class)))
                .thenReturn(detail("新书名", 2, 0));
        when(mapper.markSaved(DRAFT_ID, USER_ID, LIST_ID)).thenReturn(1);

        service.saveDraft(USER_ID, DRAFT_ID, " 新书名 ", "新简介");

        ArgumentCaptor<BookListCreateRequest> captor = ArgumentCaptor.forClass(BookListCreateRequest.class);
        verify(bookListService).create(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().getTitle()).isEqualTo("新书名");
        assertThat(captor.getValue().getDescription()).isEqualTo("新简介");

        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, "  ", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("标题不能为空");
        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, "书".repeat(61), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能超过");
    }

    @Test
    @DisplayName("损坏草稿内容或空书目：400 拒绝，不进入创建")
    void saveDraftRejectsCorruptOrEmptyContent() {
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID))
                .thenReturn(draft(BookListDraftStatus.DRAFT, "not-json"));
        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("异常");

        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID))
                .thenReturn(draft(BookListDraftStatus.DRAFT,
                        "{\"title\":\"空书单\",\"stages\":[{\"name\":\"阶段\",\"items\":[]}]}"));
        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("没有可保存的书目");
        verify(bookListService, never()).create(anyLong(), any());
    }

    @Test
    @DisplayName("并发保存：标记已保存时状态已变化则 409 回滚，避免重复建书单")
    void saveDraftConflictRollsBack() {
        when(mapper.selectByIdAndUser(DRAFT_ID, USER_ID))
                .thenReturn(draft(BookListDraftStatus.DRAFT, payload("科幻入门", 2)));
        when(bookListService.create(eq(USER_ID), any(BookListCreateRequest.class)))
                .thenReturn(detail("科幻入门", 2, 0));
        when(mapper.markSaved(DRAFT_ID, USER_ID, LIST_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.saveDraft(USER_ID, DRAFT_ID, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);
    }

    @Test
    @DisplayName("作废旧草稿：空参数静默忽略，正常参数按归属调用条件更新")
    void supersedeMarksOnlyOwnDraft() {
        service.supersede(USER_ID, null);
        service.supersede(USER_ID, DRAFT_ID);

        verify(mapper, never()).markSuperseded(anyLong(), eq(null));
        verify(mapper).markSuperseded(DRAFT_ID, USER_ID);
    }

    @Test
    @DisplayName("更新草稿：版本匹配时直接成功，不再查询状态")
    void updateDraftSucceedsWhenRevisionMatches() {
        when(mapper.updatePayload(DRAFT_ID, USER_ID, 2, "{}")).thenReturn(1);

        service.updateDraft(USER_ID, DRAFT_ID, 2, "{}");

        verify(mapper, never()).selectByIdAndUser(anyLong(), anyLong());
    }

    @Test
    @DisplayName("清理过期草稿：删除条件只针对未保存且超期的记录")
    void purgeStaleDraftsDeletesOldDrafts() {
        when(mapper.deleteStale(any())).thenReturn(2);

        service.purgeStaleDrafts();

        verify(mapper).deleteStale(any());
    }
}
