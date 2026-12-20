package com.library.ai.chat;

import com.library.ai.chat.entity.AiAgentTrace;
import com.library.ai.chat.mapper.AiAgentTraceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 轨迹落库的状态判定单测：被用户停止的一轮记 cancelled，与异常、降级区分；
 * 三者同时成立时异常优先，出过错的轮次不能被记成「用户停止」。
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
}
