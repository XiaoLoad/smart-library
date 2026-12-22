package com.library.ai.confirm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.AiAgentTraceService;
import com.library.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * B2：授权令牌服务审计与 fail-closed 行为单测。
 * <p>
 * 覆盖 asked/decided 审计事件对在签发、确认、取消、过期四条路径上的完整性——
 * 不出现「asked 之后再无下文」的悬空记录。
 */
class AiConfirmServiceTest {

    private AiConfirmService service;
    private AiAgentTraceService traceService;
    /** 审计记录：["asked:toolName"] / ["decided:toolName:outcome"] */
    private CopyOnWriteArrayList<String> audit;

    @BeforeEach
    void setUp() {
        traceService = mock(AiAgentTraceService.class);
        service = new AiConfirmService(new ObjectMapper(), traceService);
        audit = new CopyOnWriteArrayList<>();
        service.setAuditListener(10L, new AiConfirmService.ApprovalAuditListener() {
            @Override
            public void onAsked(String token, String toolName) {
                audit.add("asked:" + toolName);
            }

            @Override
            public void onDecided(String turnId, String token, String toolName, String outcome) {
                audit.add("decided:" + toolName + ":" + outcome);
            }
        });
    }

    /** 主授权：用户 1、会话 10、第 turn-1 轮的 applyBorrow */
    private String issue() {
        return service.issue(1L, 10L, "turn-1", "applyBorrow",
                Map.of("bookTitle", "围城"), "借阅《围城》", List.of());
    }

    @Test
    @DisplayName("签发记 asked；确认成功记 decided:allowed-once，事件对成对出现")
    void issueThenConsumeEmitsAskedAndAllowedOnce() {
        String token = issue();
        assertThat(audit).containsExactly("asked:applyBorrow");

        AiConfirmService.PendingConfirm pc = service.consume(token, 1L, "applyBorrow", 10L);
        assertThat(pc).isNotNull();
        assertThat(pc.toolName()).isEqualTo("applyBorrow");
        assertThat(pc.args()).containsEntry("bookTitle", "围城");
        assertThat(audit).containsExactly("asked:applyBorrow", "decided:applyBorrow:allowed-once");
    }

    @Test
    @DisplayName("用户取消记 decided:cancelled，令牌立即失效")
    void revokeEmitsCancelled() {
        String token = issue();
        service.revoke(token);

        assertThat(service.consume(token, 1L, "applyBorrow", 10L)).isNull();
        assertThat(audit).containsExactly("asked:applyBorrow", "decided:applyBorrow:cancelled");
    }

    /**
     * 用替换 pending 条目的方式构造场景（record 字段 final，无法反射改单字段）。
     * map 可访问：条目键为 token，替换整条记录不影响其余状态。
     */
    @SuppressWarnings("unchecked")
    private void replacePending(String token, AiConfirmService.PendingConfirm replacement)
            throws Exception {
        java.lang.reflect.Field f = AiConfirmService.class.getDeclaredField("pending");
        f.setAccessible(true);
        ((java.util.Map<String, AiConfirmService.PendingConfirm>) f.get(service))
                .put(token, replacement);
    }

    private AiConfirmService.PendingConfirm getPending(String token) throws Exception {
        java.lang.reflect.Field f = AiConfirmService.class.getDeclaredField("pending");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, AiConfirmService.PendingConfirm> map =
                (java.util.Map<String, AiConfirmService.PendingConfirm>) f.get(service);
        return map.get(token);
    }

    @Test
    @DisplayName("过期令牌 consume 时记 decided:expired 并清除")
    void expiredConsumeEmitsExpired() throws Exception {
        String token = issue();
        AiConfirmService.PendingConfirm pc = getPending(token);
        // 以同一 token 重登一条 createdAt 在 61 秒前的记录（TTL=60s），构造过期令牌
        replacePending(token, new AiConfirmService.PendingConfirm(
                pc.token(), pc.userId(), pc.conversationId(), pc.turnId(), pc.toolName(),
                pc.args(), pc.argsDigest(), pc.title(), pc.rows(),
                System.currentTimeMillis() - 61_000L));

        assertThat(service.consume(token, 1L, "applyBorrow", 10L)).isNull();
        assertThat(audit).containsExactly("asked:applyBorrow", "decided:applyBorrow:expired");
    }

    @Test
    @DisplayName("用户身份不匹配：拒绝但不消费令牌、不记 decided（rightful 用户仍可确认）")
    void wrongUserRejectsWithoutConsuming() {
        String token = issue();
        assertThat(service.consume(token, 2L, "applyBorrow", 10L)).isNull();
        // 只有 asked，无 decided——令牌未被裁决
        assertThat(audit).containsExactly("asked:applyBorrow");
        assertThat(service.consume(token, 1L, "applyBorrow", 10L)).isNotNull();
    }

    @Test
    @DisplayName("工具名不匹配：拒绝但不消费（防拿 A 工具令牌执行 B）")
    void wrongToolRejectsWithoutConsuming() {
        String token = issue();
        assertThat(service.consume(token, 1L, "requestReturn", 10L)).isNull();
        assertThat(audit).containsExactly("asked:applyBorrow");
    }

    @Test
    @DisplayName("会话不匹配：拒绝但不消费（防跨会话重放）")
    void wrongConversationRejectsWithoutConsuming() {
        String token = issue();
        assertThat(service.consume(token, 1L, "applyBorrow", 99L)).isNull();
        assertThat(audit).containsExactly("asked:applyBorrow");
    }

    @Test
    @DisplayName("参数摘要校验兜底：快照参数被外部篡改后 consume 拒绝")
    void tamperedArgsDigestRejected() throws Exception {
        String token = issue();
        AiConfirmService.PendingConfirm pc = getPending(token);
        // 以同一 token 重登一条 args 被篡改的记录（摘要基于原参数，校验应拒绝）
        replacePending(token, new AiConfirmService.PendingConfirm(
                pc.token(), pc.userId(), pc.conversationId(), pc.turnId(), pc.toolName(),
                Map.of("bookTitle", "被篡改的书"), pc.argsDigest(), pc.title(), pc.rows(),
                pc.createdAt()));
        assertThat(service.consume(token, 1L, "applyBorrow", 10L)).isNull();
        assertThat(audit).containsExactly("asked:applyBorrow");
    }

    @Test
    @DisplayName("本轮同类一并确认：同轮同工具的待确认授权一并消费，其他轮与其他工具不动")
    void consumeSiblingsTakesOnlySameTurnAndTool() {
        String primary = issue();
        String sibling = service.issue(1L, 10L, "turn-1", "applyBorrow",
                Map.of("bookTitle", "活着"), "借阅《活着》", List.of());
        String otherTurn = service.issue(1L, 10L, "turn-2", "applyBorrow",
                Map.of("bookTitle", "许三观卖血记"), "借阅《许三观卖血记》", List.of());
        String otherTool = service.issue(1L, 10L, "turn-1", "renewMyBorrow",
                Map.of("borrowNo", "BR1"), "续借《围城》", List.of());

        // 主令牌先行消费，再一并确认本轮其余同类
        assertThat(service.consume(primary, 1L, "applyBorrow", 10L)).isNotNull();
        List<AiConfirmService.PendingConfirm> siblings =
                service.consumeSiblings("turn-1", 1L, "applyBorrow", 10L);

        assertThat(siblings).extracting(AiConfirmService.PendingConfirm::token).containsExactly(sibling);
        assertThat(siblings.get(0).title()).isEqualTo("借阅《活着》");
        // 一并消费的令牌已失效；其他轮、其他工具的仍待确认
        assertThat(service.consume(sibling, 1L, "applyBorrow", 10L)).isNull();
        assertThat(service.consume(otherTurn, 1L, "applyBorrow", 10L)).isNotNull();
        assertThat(service.consume(otherTool, 1L, "renewMyBorrow", 10L)).isNotNull();
        // 主、兄弟、另一轮三笔 applyBorrow 与另一工具各记一次 allowed-once，没有多记
        assertThat(audit).filteredOn(a -> a.equals("decided:applyBorrow:allowed-once")).hasSize(3);
        assertThat(audit).contains("decided:renewMyBorrow:allowed-once");
    }

    @Test
    @DisplayName("一并确认不越界：别人的令牌取不走；轮次标识为空时什么都不动")
    void consumeSiblingsRespectsOwnerAndBlankTurn() {
        String foreign = service.issue(2L, 10L, "turn-1", "applyBorrow",
                Map.of("bookTitle", "围城"), "别人的借阅", List.of());
        String mine = service.issue(1L, 10L, "turn-1", "applyBorrow",
                Map.of("bookTitle", "活着"), "自己的借阅", List.of());

        List<AiConfirmService.PendingConfirm> siblings =
                service.consumeSiblings("turn-1", 1L, "applyBorrow", 10L);

        assertThat(siblings).extracting(AiConfirmService.PendingConfirm::token).containsExactly(mine);
        // 别人的令牌没被这次一并确认动过，仍待它所属的用户确认
        assertThat(service.consume(foreign, 2L, "applyBorrow", 10L)).isNotNull();

        String untouched = service.issue(1L, 10L, "turn-9", "applyBorrow",
                Map.of("bookTitle", "围城"), "t", List.of());
        assertThat(service.consumeSiblings(null, 1L, "applyBorrow", 10L)).isEmpty();
        assertThat(service.consumeSiblings(" ", 1L, "applyBorrow", 10L)).isEmpty();
        assertThat(service.consume(untouched, 1L, "applyBorrow", 10L)).isNotNull();
    }

    @Test
    @DisplayName("按轮次作废：只作废该轮签发的授权，其他轮的不受影响，各记 decided:cancelled")
    void revokeTurnCancelsOnlyThatTurn() {
        String mine = issue();
        String mineToo = service.issue(1L, 10L, "turn-1", "renewMyBorrow",
                Map.of("borrowNo", "BR1"), "续借《围城》", List.of());
        String other = service.issue(1L, 10L, "turn-2", "applyBorrow",
                Map.of("bookTitle", "活着"), "另一轮的借阅", List.of());

        service.revokeTurn("turn-1");

        assertThat(service.consume(mine, 1L, "applyBorrow", 10L)).isNull();
        assertThat(service.consume(mineToo, 1L, "renewMyBorrow", 10L)).isNull();
        assertThat(service.consume(other, 1L, "applyBorrow", 10L)).isNotNull();
        assertThat(audit).contains("decided:applyBorrow:cancelled", "decided:renewMyBorrow:cancelled");
        assertThat(audit).filteredOn(a -> a.endsWith(":cancelled")).hasSize(2);
    }

    @Test
    @DisplayName("容量上限 fail-closed：1000 条待确认时拒绝新授权请求")
    void capacityGuardRejectsIssue() {
        for (int i = 0; i < 1000; i++) {
            service.issue((long) i, 10L, "turn-" + i, "applyBorrow", Map.of(), "t" + i, List.of());
        }
        assertThatThrownBy(() -> service.issue(1L, 10L, "turn-1", "applyBorrow", Map.of(), "x", List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("授权请求过多");
    }

    @Test
    @DisplayName("审计回调抛异常不影响主流程（回调吞异常）")
    void auditListenerFailureDoesNotBreakIssue() {
        AiConfirmService s = new AiConfirmService(new ObjectMapper(), mock(AiAgentTraceService.class));
        s.setAuditListener(10L, new AiConfirmService.ApprovalAuditListener() {
            @Override
            public void onAsked(String token, String toolName) {
                throw new RuntimeException("audit down");
            }

            @Override
            public void onDecided(String turnId, String token, String toolName, String outcome) {
                throw new RuntimeException("audit down");
            }
        });
        String token = s.issue(1L, 10L, "turn-1", "applyBorrow", Map.of(), "t", List.of());
        assertThat(token).startsWith("cfm_");
        assertThat(s.consume(token, 1L, "applyBorrow", 10L)).isNotNull();
    }

    @Test
    @DisplayName("流结束后监听器已解除：确认、取消、按轮作废、过期的裁决仍按令牌签发时的轮次补录到轨迹行")
    void decidedIsAppendedAfterListenerReleased() throws Exception {
        String token = service.issue(1L, 10L, "turn-9", "applyBorrow",
                Map.of("bookTitle", "围城"), "借阅《围城》", List.of());
        String sibling = service.issue(1L, 10L, "turn-9", "renewMyBorrow",
                Map.of("borrowNo", "BR1"), "续借《围城》", List.of());
        String expired = service.issue(1L, 10L, "turn-9", "requestReturn",
                Map.of("borrowNo", "BR1"), "归还《围城》", List.of());
        // 本轮轨迹落库后监听器被解除；用户过了一会儿才处理授权卡
        service.clearAuditListener(10L);
        audit.clear();

        assertThat(service.consume(token, 1L, "applyBorrow", 10L)).isNotNull();
        service.revoke(issue());
        // 过期路径：把一张仍待确认的卡改成 61 秒前签发（有效期 60 秒）再去消费
        AiConfirmService.PendingConfirm pc = getPending(expired);
        replacePending(expired, new AiConfirmService.PendingConfirm(
                pc.token(), pc.userId(), pc.conversationId(), pc.turnId(), pc.toolName(),
                pc.args(), pc.argsDigest(), pc.title(), pc.rows(),
                System.currentTimeMillis() - 61_000L));
        assertThat(service.consume(expired, 1L, "requestReturn", 10L)).isNull();
        // 按轮作废：这一轮剩下的待确认授权（续借那张）一并作废
        service.revokeTurn("turn-9");

        // 四条路径都按令牌自己的轮次补录，监听器一次都没被调用
        verify(traceService).appendApprovalDecided("turn-9", "applyBorrow", "allowed-once");
        verify(traceService).appendApprovalDecided("turn-1", "applyBorrow", "cancelled");
        verify(traceService).appendApprovalDecided("turn-9", "renewMyBorrow", "cancelled");
        verify(traceService).appendApprovalDecided("turn-9", "requestReturn", "expired");
        assertThat(audit).isEmpty();
    }

    @Test
    @DisplayName("流内裁决两条通道都走：监听器拿到令牌自己的轮次，轨迹行按它补录")
    void decidedCarriesItsOwnTurnIdToBothChannels() {
        String stale = service.issue(1L, 10L, "turn-old", "applyBorrow", Map.of(), "上一轮的借阅", List.of());
        List<String> seenTurns = new CopyOnWriteArrayList<>();
        service.setAuditListener(10L, new AiConfirmService.ApprovalAuditListener() {
            @Override
            public void onAsked(String token, String toolName) {
            }

            @Override
            public void onDecided(String turnId, String token, String toolName, String outcome) {
                seenTurns.add(turnId);
            }
        });

        service.revoke(stale);

        // 同会话当前这轮的监听器据此认出「不是本轮签发的授权」，不把它记进本轮轨迹
        assertThat(seenTurns).containsExactly("turn-old");
        verify(traceService).appendApprovalDecided("turn-old", "applyBorrow", "cancelled");
    }
}
