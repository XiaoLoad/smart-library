package com.library.ai.chat;

import com.library.ai.chat.entity.AiAgentTrace;
import com.library.ai.chat.mapper.AiAgentTraceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 轨迹落库的单测：状态判定（被用户停止的一轮记 cancelled，与异常、降级区分；三者同时成立时
 * 异常优先，出过错的轮次不能被记成「用户停止」），以及流结束后授权裁决的补录。
 */
class AiAgentTraceServiceTest {

    private AiAgentTraceService service;
    private AiAgentTraceMapper mapper;

    @BeforeEach
    void setUp() {
        service = new AiAgentTraceService();
        mapper = mock(AiAgentTraceMapper.class);
        ReflectionTestUtils.setField(service, "traceMapper", mapper);
    }

    /** 落库并返回最后一条轨迹（同一用例里落多次时取最后一条） */
    private AiAgentTrace save(AiAgentTraceService.Collector collector) {
        service.save(collector);
        ArgumentCaptor<AiAgentTrace> captor = ArgumentCaptor.forClass(AiAgentTrace.class);
        verify(mapper, atLeastOnce()).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("被用户停止的一轮：状态记 cancelled，已执行的工具照常记入")
    void cancelledTurnHasCancelledStatus() {
        AiAgentTraceService.Collector c = service.newCollector(10L, 1L, 1, "帮我借书");
        c.recordTool("queryBooks");
        c.markCancelled();

        AiAgentTrace trace = save(c);

        assertThat(trace.getStatus()).isEqualTo("cancelled");
        assertThat(trace.getToolCount()).isEqualTo(1);
        assertThat(trace.getGateTriggered()).isZero();
    }

    @Test
    @DisplayName("异常优先于停止：出了错的一轮不因为同时被停止而记成 cancelled")
    void errorWinsOverCancelled() {
        AiAgentTraceService.Collector c = service.newCollector(10L, 1L, 1, "帮我借书");
        c.markCancelled();
        c.markError("上游超时");

        assertThat(save(c).getStatus()).isEqualTo("error");
    }

    @Test
    @DisplayName("没有被停止的轮次状态不变：降级记 degraded，其余记 success")
    void statusUnchangedWithoutCancel() {
        AiAgentTraceService.Collector degraded = service.newCollector(10L, 1L, 1, "查书");
        degraded.markDegraded();
        assertThat(save(degraded).getStatus()).isEqualTo("degraded");

        assertThat(save(service.newCollector(10L, 1L, 1, "你好")).getStatus()).isEqualTo("success");
    }

    @Test
    @DisplayName("流结束后的授权裁决按轮次补录到轨迹行，条目与收集器记进轨迹的格式一致")
    void decidedIsAppendedToStoredTrace() {
        service.appendApprovalDecided("turn-1", "applyBorrow", "allowed-once");

        ArgumentCaptor<String> entry = ArgumentCaptor.forClass(String.class);
        verify(mapper).appendApprovalAudit(eq("turn-1"), entry.capture());
        assertThat(entry.getValue()).isEqualTo("decided:applyBorrow:allowed-once");

        AiAgentTraceService.Collector c = service.newCollector(10L, 1L, 1, "帮我借书");
        c.recordApprovalAsked("applyBorrow");
        c.recordApprovalDecided("applyBorrow", "allowed-once");
        assertThat(save(c).getApprovalAudit())
                .isEqualTo("[\"asked:applyBorrow\",\"decided:applyBorrow:allowed-once\"]");
    }

    @Test
    @DisplayName("轮次、工具名或结果缺一的裁决不补录；补录出错不影响确认主流程")
    void appendDecidedSkipsIncompleteAndSwallowsFailure() {
        service.appendApprovalDecided(null, "applyBorrow", "allowed-once");
        service.appendApprovalDecided(" ", "applyBorrow", "allowed-once");
        service.appendApprovalDecided("turn-1", " ", "allowed-once");
        service.appendApprovalDecided("turn-1", "applyBorrow", null);
        verify(mapper, never()).appendApprovalAudit(any(), any());

        doThrow(new RuntimeException("db down")).when(mapper)
                .appendApprovalAudit("turn-2", "decided:batch:cancelled");
        assertThatCode(() -> service.appendApprovalDecided("turn-2", "batch", "cancelled"))
                .doesNotThrowAnyException();
    }
}
