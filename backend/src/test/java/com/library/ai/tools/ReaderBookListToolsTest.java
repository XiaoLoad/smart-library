package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.booklist.BookListAiService;
import com.library.ai.dto.BookListDraftItemVo;
import com.library.ai.dto.BookListDraftStageVo;
import com.library.ai.dto.BookListDraftVo;
import com.library.booklist.entity.BookListDraft;
import com.library.booklist.service.BookListDraftService;
import com.library.common.BookListDraftStatus;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 书单工具单测：生成/调整返回的预览快照带 draftId/revision 与 booklist_preview 类型，
 * 模型可据此引用卡片并继续调整；保存工具有效参数时走写门禁。
 */
class ReaderBookListToolsTest {

    private static AiToolContext ctx(BookListAiService aiService, BookListDraftService draftService) {
        return new AiToolContext(null, null, null, null, null, null, null, null,
                null, null, null, null, null, aiService, null, null, new ObjectMapper(), draftService, null, null);
    }

    private static BookListDraftVo draftVo(long draftId, int revision) {
        BookListDraftVo vo = new BookListDraftVo();
        vo.setDraftId(draftId);
        vo.setRevision(revision);
        vo.setTitle("科幻入门");
        vo.setDescription("简介");
        vo.setGuide("## 导读");
        vo.setSource(1);
        BookListDraftStageVo stage = new BookListDraftStageVo();
        stage.setName("阶段一");
        stage.setGoal("目标");
        BookListDraftItemVo item = new BookListDraftItemVo();
        item.setBookId(1L);
        item.setTitle("三体");
        item.setAuthor("刘慈欣");
        item.setReason("硬科幻");
        stage.getItems().add(item);
        vo.getStages().add(stage);
        vo.setTotal(1);
        vo.setMeta(new java.util.LinkedHashMap<>(Map.of("strategyLabel", "主题语义召回")));
        return vo;
    }

    private static BookListDraft draft(long id, int status) {
        BookListDraft draft = new BookListDraft();
        draft.setId(id);
        draft.setUserId(7L);
        draft.setStatus(status);
        draft.setRevision(1);
        draft.setPayload("""
                {"title":"科幻入门","description":"简介","guide":"## 导读","source":1,"total":1,
                 "stages":[{"name":"阶段一","goal":"目标","items":[
                   {"bookId":1,"title":"三体","reason":"硬科幻"}
                 ]}],
                 "meta":{"strategyLabel":"主题语义召回"}}""");
        return draft;
    }

    @Test
    @DisplayName("调整书单：返回带 draftId/revision 的预览，事件快照标记为 booklist_preview 并附卡片呈现说明")
    void adjustBookListEmitsPreviewSnapshot() {
        BookListAiService aiService = mock(BookListAiService.class);
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(7L, 88L)).thenReturn(draft(88L, BookListDraftStatus.DRAFT));
        when(aiService.adjustDraft(7L, 88L, "换成入门书")).thenReturn(draftVo(88L, 3));
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(aiService, draftService));
        List<String[]> events = new ArrayList<>();
        tools.setEventEmitter((toolName, phase, detail, data) -> {
            events.add(new String[]{toolName, phase, detail, data});
            return "end".equals(phase) ? "c2" : null;
        });

        Map<String, Object> result = tools.adjustBookListDraft(88L, "换成入门书");

        assertThat(result).containsEntry("draftId", 88L).containsEntry("revision", 3);
        assertThat((String) result.get("nextStep")).contains("继续在对话中提出修改");
        @SuppressWarnings("unchecked")
        Map<String, Object> presentation = (Map<String, Object>) result.get("_presentation");
        assertThat(presentation).containsEntry("card", "c2");
        assertThat(events).hasSize(2);
        String endSnapshot = events.get(1)[3];
        assertThat(endSnapshot)
                .contains("\"type\":\"booklist_preview\"")
                .contains("\"draftId\":88")
                .contains("\"revision\":3")
                .contains("\"stages\"");
    }

    @Test
    @DisplayName("生成书单：返回 nextStep 带 draftId，提示可继续对话调整或点卡片保存")
    void generateBookListMentionsDraftId() {
        BookListAiService aiService = mock(BookListAiService.class);
        when(aiService.generateDraft(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.any())).thenReturn(draftVo(99L, 1));
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(aiService, null));

        Map<String, Object> result = tools.generateBookList("科幻", 6, false);

        assertThat(result).containsEntry("draftId", 99L).containsEntry("revision", 1);
        assertThat((String) result.get("nextStep"))
                .contains("draftId=99")
                .contains("继续在对话中提出修改")
                .contains("保存这份书单");
    }

    @Test
    @DisplayName("跨轮调整未传 draftId：自动使用当前对话最近的一份书单草稿")
    void adjustWithoutDraftIdUsesConversationDraft() {
        BookListAiService aiService = mock(BookListAiService.class);
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(7L, 77L)).thenReturn(draft(77L, BookListDraftStatus.DRAFT));
        when(aiService.adjustDraft(7L, 77L, "减少到5本")).thenReturn(draftVo(77L, 3));
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(aiService, draftService), 77L);

        Map<String, Object> result = tools.adjustBookListDraft(null, "减少到5本");

        assertThat(result).containsEntry("draftId", 77L).containsEntry("revision", 3);
    }

    @Test
    @DisplayName("本对话无草稿且未传 draftId：不再跨会话回退旧草稿，引导改用已保存书单工具")
    void saveWithoutConversationDraftDoesNotFallback() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(null, draftService));
        List<String> toolNames = new ArrayList<>();
        tools.setPermissionMode(PermissionMode.CONFIRM);
        tools.setBatchCollector((toolName, title, rows, args) -> {
            toolNames.add(toolName);
            return "c1";
        });

        assertThatThrownBy(() -> tools.saveBookListDraft(null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("当前对话没有可用的书单草稿")
                .hasMessageContaining("已保存书单管理工具");
        assertThat(toolNames).isEmpty();
        verify(draftService, never()).findLatestActive(anyLong());
    }

    @Test
    @DisplayName("显式传了不属于本人的 draftId：直接 404，不静默回退到其他草稿")
    void explicitForeignDraftIdRejected() {
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(7L, 999L)).thenReturn(null);
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(null, draftService));

        assertThatThrownBy(() -> tools.adjustBookListDraft(999L, "减少到5本"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("书单草稿不存在或无权访问")
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(404);
    }

    @Test
    @DisplayName("数量未达标：工具返回要求/实际/差额/失败原因，并引导说明馆藏不足、不要重复增加")
    void adjustShortageExplainsFailureReason() {
        BookListAiService aiService = mock(BookListAiService.class);
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(7L, 77L)).thenReturn(draft(77L, BookListDraftStatus.DRAFT));
        BookListDraftVo vo = draftVo(77L, 3);
        vo.setTotal(8);
        vo.getMeta().put("requestedCount", 12);
        vo.getMeta().put("actualCount", 8);
        vo.getMeta().put("insufficient", true);
        when(aiService.adjustDraft(7L, 77L, "增加至12本")).thenReturn(vo);
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(aiService, draftService));

        Map<String, Object> result = tools.adjustBookListDraft(77L, "增加至12本");

        assertThat(result).containsEntry("requestedCount", 12)
                .containsEntry("actualCount", 8)
                .containsEntry("insufficient", true)
                .containsEntry("shortfall", 4);
        assertThat((String) result.get("failureReason")).contains("馆藏").contains("少 4 本");
        assertThat((String) result.get("nextStep"))
                .contains("未达到目标数量")
                .contains("实际 8 本")
                .contains("不要重复调用 adjustBookListDraft");
    }

    @Test
    @DisplayName("模型传入不属于本人的 draftId：直接 404，不静默改本对话或其他草稿")
    void wrongDraftIdRejectedInsteadOfFallback() {
        BookListAiService aiService = mock(BookListAiService.class);
        BookListDraftService draftService = mock(BookListDraftService.class);
        when(draftService.findOwned(7L, 999L)).thenReturn(null);
        when(draftService.findOwned(7L, 77L)).thenReturn(draft(77L, BookListDraftStatus.DRAFT));
        ReaderBookListTools tools = new ReaderBookListTools(7L, 2, ctx(aiService, draftService), 77L);

        assertThatThrownBy(() -> tools.adjustBookListDraft(999L, "换成入门书"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("书单草稿不存在或无权访问")
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(404);
        verify(aiService, never()).adjustDraft(anyLong(), anyLong(), org.mockito.ArgumentMatchers.anyString());
    }
}
