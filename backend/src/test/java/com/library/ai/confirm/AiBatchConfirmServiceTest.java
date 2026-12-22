package com.library.ai.confirm;

import com.library.ai.chat.AiAgentTraceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * 批量授权的单测：批次记得签发它的那一轮，确认、取消、过期的裁决都按这个轮次补录到轨迹
 * （补录不依赖随流解除的监听器，与单笔授权同理）。
 */
class AiBatchConfirmServiceTest {

    private static final String TURN_ID = "turn-1";

    private AiBatchConfirmService service;
    private AiAgentTraceService traceService;

    @BeforeEach
    void setUp() {
        service = new AiBatchConfirmService();
        traceService = mock(AiAgentTraceService.class);
        ReflectionTestUtils.setField(service, "traceService", traceService);
    }

    private static List<AiBatchConfirmService.BatchItem> items() {
        return List.of(new AiBatchConfirmService.BatchItem(
                "applyBorrow", "借阅《围城》", List.of(), Map.of("bookTitle", "围城")));
    }

    @Test
    @DisplayName("批量卡明细：操作项用中文标题与具体参数，不出现工具函数名")
    void mergeRowsShowsTitleInsteadOfToolName() {
        List<AiBatchConfirmService.BatchItem> items = List.of(new AiBatchConfirmService.BatchItem(
                "cancelMyBorrow", "取消取书《三体·地球往事》",
                List.of(Map.of("key", "借阅码", "value", "BR202612220001")),
                Map.of("borrowNo", "BR202612220001")));

        List<Map<String, String>> rows = AiBatchConfirmService.mergeRows(items);

        assertThat(rows).extracting(r -> r.get("key") + "=" + r.get("value"))
                .containsExactly("操作 1=取消取书《三体·地球往事》", "借阅码=BR202612220001");
        assertThat(rows.toString()).doesNotContain("cancelMyBorrow");
    }

    @Test
    @DisplayName("确认与取消：裁决按批次签发时的轮次补录到轨迹，记为 batch")
    void decidedIsAppendedWithIssuingTurn() {
        String confirmed = service.issue(1L, 10L, TURN_ID, items());
        String cancelled = service.issue(1L, 10L, TURN_ID, items());

        assertThat(service.consume(confirmed, 1L, 10L)).isNotNull();
        assertThat(service.revoke(cancelled)).isTrue();

        verify(traceService).appendApprovalDecided(TURN_ID, "batch", "allowed-once");
        verify(traceService).appendApprovalDecided(TURN_ID, "batch", "cancelled");
    }

    @Test
    @DisplayName("批次过期：消费时记 expired 并清除；到期未被理会的批次在下一次签发时清理，同样补录")
    void expiredBatchIsPurgedAndRecorded() throws Exception {
        String consumeMe = service.issue(1L, 10L, TURN_ID, items());
        String lingering = service.issue(1L, 10L, TURN_ID, items());
        // 两个批次都改成 121 秒前签发（有效期 120 秒）：一个随后被消费，一个无人理会
        Field pendingField = AiBatchConfirmService.class.getDeclaredField("pending");
        pendingField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, AiBatchConfirmService.PendingBatch> pending =
                (Map<String, AiBatchConfirmService.PendingBatch>) pendingField.get(service);
        for (String token : List.of(consumeMe, lingering)) {
            AiBatchConfirmService.PendingBatch pb = pending.get(token);
            pending.put(token, new AiBatchConfirmService.PendingBatch(pb.token(), pb.userId(), pb.conversationId(),
                    pb.turnId(), pb.items(), System.currentTimeMillis() - 121_000L));
        }

        assertThat(service.consume(consumeMe, 1L, 10L)).isNull();
        assertThat(service.issue(1L, 10L, "turn-2", items())).startsWith("bat_");

        // 被消费的那个与随后签发时清理掉的那个各补录一条 expired；新签发的批次还没有裁决，不补录
        verify(traceService, times(2)).appendApprovalDecided(TURN_ID, "batch", "expired");
        verifyNoMoreInteractions(traceService);
    }
}
