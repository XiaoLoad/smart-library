package com.library.ai.confirm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.AiAgentTraceService;
import com.library.ai.chat.AiSessionService;
import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.ai.tools.AiToolGateway;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 授权确认执行的单测：「本轮其余同类授权一并确认」的范围与结果回报。
 * <p>
 * 令牌的签发与消费走真实的 AiConfirmService，工具网关用替身，不依赖数据库与 SSE 通道。
 */
class AiConfirmationExecutorTest {

    private AiConfirmationExecutor executor;
    private AiConfirmService confirmService;
    private AiToolGateway gateway;
    private AiMessageMapper messageMapper;

    @BeforeEach
    void setUp() {
        executor = new AiConfirmationExecutor();
        confirmService = new AiConfirmService(new ObjectMapper(), mock(AiAgentTraceService.class));
        gateway = mock(AiToolGateway.class);
        messageMapper = mock(AiMessageMapper.class);
        ReflectionTestUtils.setField(executor, "aiConfirmService", confirmService);
        ReflectionTestUtils.setField(executor, "aiToolGateway", gateway);
        ReflectionTestUtils.setField(executor, "aiSessionService", mock(AiSessionService.class));
        executor.setMessageMapper(messageMapper);
    }

    private String issue(String bookTitle) {
        return confirmService.issue(1L, 10L, "turn-1", "applyBorrow",
                Map.of("bookTitle", bookTitle), "借阅《" + bookTitle + "》", List.of());
    }

    private static Map<String, Object> okResult(String borrowNo) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        r.put("borrowNo", borrowNo);
        r.put("message", "借阅成功：" + borrowNo);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> byToken(List<Map<String, Object>> items, String token) {
        return items.stream().filter(i -> token.equals(i.get("token"))).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("一并确认：主操作之后逐个执行同轮同类授权，成败逐项回报，主操作结果原样保留")
    void applyToTurnRunsSiblingsAndReportsEach() {
        String primary = issue("围城");
        String ok = issue("活着");
        String failed = issue("檀香刑");
        when(gateway.executeConfirmed(eq(1L), eq("applyBorrow"), any()))
                .thenAnswer(inv -> okResult("BR-" + inv.getArgument(2, Map.class).get("bookTitle")));
        when(gateway.executeConfirmed(eq(1L), eq("applyBorrow"), argThat(a -> "檀香刑".equals(a.get("bookTitle")))))
                .thenThrow(new BusinessException(409, "该书已被借出"));

        Map<String, Object> out = executor.confirmWrite(primary, 1L, "applyBorrow", 10L, true);

        assertThat(out.get("borrowNo")).isEqualTo("BR-围城");
        List<Map<String, Object>> extra = (List<Map<String, Object>>) out.get("alsoConfirmed");
        assertThat(extra).hasSize(2);
        assertThat(byToken(extra, ok)).containsEntry("success", true).containsEntry("message", "借阅成功：BR-活着");
        assertThat(byToken(extra, failed)).containsEntry("success", false).containsEntry("message", "该书已被借出");
        // 主操作与执行过的兄弟授权各落一条系统回执；失败的那笔没有
        verify(messageMapper, times(2)).insert(any(AiMessage.class));
    }

    @Test
    @DisplayName("主操作失败时照旧抛错，兄弟授权保持待确认")
    void primaryFailureLeavesSiblingsPending() {
        String primary = issue("围城");
        String sibling = issue("活着");
        when(gateway.executeConfirmed(eq(1L), eq("applyBorrow"), any()))
                .thenThrow(new BusinessException(409, "借阅额度已满"));

        assertThatThrownBy(() -> executor.confirmWrite(primary, 1L, "applyBorrow", 10L, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("额度已满");

        // 只执行了主操作那一次；兄弟卡没被执行，令牌仍待确认
        verify(gateway, times(1)).executeConfirmed(eq(1L), eq("applyBorrow"), any());
        assertThat(confirmService.listPending(10L, 1L))
                .extracting(AiConfirmService.PendingConfirm::token)
                .containsExactly(sibling);
    }

    @Test
    @DisplayName("未勾选一并确认：只执行这一张卡，返回值里没有 alsoConfirmed")
    void withoutApplyToTurnRunsOnlyThisCard() {
        String primary = issue("围城");
        String sibling = issue("活着");
        when(gateway.executeConfirmed(eq(1L), eq("applyBorrow"), any())).thenReturn(okResult("BR-围城"));

        Map<String, Object> out = executor.confirmWrite(primary, 1L, "applyBorrow", 10L, false);

        assertThat(out).doesNotContainKey("alsoConfirmed");
        verify(gateway, times(1)).executeConfirmed(eq(1L), eq("applyBorrow"), any());
        assertThat(confirmService.listPending(10L, 1L))
                .extracting(AiConfirmService.PendingConfirm::token)
                .containsExactly(sibling);
    }
}
