package com.library.ai.confirm;

import com.library.ai.chat.AiAgentTraceService;
import com.library.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.library.ai.chat.AiService;

/**
 * 批量授权服务（M7，batch 档位）。
 * <p>
 * 与 {@link AiConfirmService} 的单笔令牌不同，批量授权把<b>本轮多个写操作</b>打包成
 * 一个批次：前端只弹一张批量授权卡（rows 汇总各项明细），用户确认后服务端按顺序
 * 执行全部操作，逐项返回结果。
 * <p>
 * 安全模型与单笔一致：客户端只回传批次令牌，参数全部取自服务端保存的副本；
 * 部分失败不影响已成功项（各项独立 try-catch），结果如实逐项回报。
 */
@Service
public class AiBatchConfirmService {

    /** 批次有效期（秒）：与单笔授权卡一致 */
    /** 批次有效期（秒）：超过即失效，需用户重新发起 */
    public static final long BATCH_TTL_SECONDS = 120L;

    private final SecureRandomHolder random = new SecureRandomHolder();
    @Autowired private AiAgentTraceService traceService;
    /** 待确认批次：token → 批次 */
    private final Map<String, PendingBatch> pending = new ConcurrentHashMap<>();

    /** 批次中的一项写操作 */
    public record BatchItem(String toolName, String title,
                            List<Map<String, String>> rows, Map<String, Object> args) {
    }

    /**
     * 待确认批次：令牌 + 本轮收集到的全部写操作。
     *
     * @param turnId 签发时所在的那一轮对话（轨迹的 turnId）：批次的裁决按它补录到轨迹
     */
    public record PendingBatch(String token, Long userId, Long conversationId, String turnId,
                               List<BatchItem> items, long createdAt) {
    }

    /**
     * 批次审计回调（B2，对齐 harness 的 approval/asked + approval/decided 事件对）：
     * 批量卡签发记 asked，批次裁决记 decided。由 AiService 注入，只覆盖「流还在跑」的阶段；
     * 流结束后的裁决走 {@link AiAgentTraceService#appendApprovalDecided}（见 {@link #fireDecided}）。
     */
    public interface BatchApprovalAuditListener {
        void onAsked(String token, int itemCount);

        /**
         * @param turnId  签发这个批次的轮次（轨迹的 turnId）；监听器据此只认本轮签发的批次
         * @param outcome allowed-once / cancelled / expired
         */
        void onDecided(String turnId, String token, String outcome);
    }

    /**
     * 批次审计监听器按会话隔离登记（多会话并行流支持，与 AiConfirmService 同因）：
     * 单例覆盖式注入在两路会话流并行时会把审计记到错误会话的轨迹里。
     */
    private final Map<Long, BatchApprovalAuditListener> auditListeners = new ConcurrentHashMap<>();

    /** 注入批次审计回调（按会话绑定） */
    public void setAuditListener(Long conversationId, BatchApprovalAuditListener listener) {
        if (conversationId != null) {
            auditListeners.put(conversationId, listener);
        }
    }

    /** 本轮轨迹落库后移除审计回调（AiService 调用） */
    public void clearAuditListener(Long conversationId) {
        if (conversationId != null) {
            auditListeners.remove(conversationId);
        }
    }

    private void fireAsked(String token, Long conversationId, int itemCount) {
        BatchApprovalAuditListener l = conversationId == null ? null : auditListeners.get(conversationId);
        if (l != null) {
            try {
                l.onAsked(token, itemCount);
            } catch (Exception ignored) {
            }
        }
    }

    /** 与 {@link AiConfirmService#fireDecided} 同理：落库补录按批次签发时的轮次走，不依赖随流解除的监听器 */
    private void fireDecided(PendingBatch pb, String outcome) {
        traceService.appendApprovalDecided(pb.turnId(), "batch", outcome);
        BatchApprovalAuditListener l = pb.conversationId() == null ? null : auditListeners.get(pb.conversationId());
        if (l != null) {
            try {
                l.onDecided(pb.turnId(), pb.token(), outcome);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 登记批量授权请求。
     *
     * @param userId         发起用户
     * @param conversationId 会话 ID
     * @param turnId         签发时所在的那一轮对话（轨迹的 turnId），批次的裁决按它补录到轨迹
     * @param items          本轮收集到的写操作列表（非空）
     * @return 不透明批次令牌
     */
    public String issue(Long userId, Long conversationId, String turnId, List<BatchItem> items) {
        purgeExpired();
        if (pending.size() >= 200) {
            throw new BusinessException(429, "授权请求过多，请稍后再试");
        }
        String token = "bat_" + random.token();
        pending.put(token, new PendingBatch(token, userId, conversationId, turnId,
                List.copyOf(items), System.currentTimeMillis()));
        // B2：asked 审计
        fireAsked(token, conversationId, items.size());
        return token;
    }

    /**
     * 校验并消费批次（一次性）。校验项与单笔一致：存在性、有效期、用户、会话。
     * 工具名不校验——批量卡是整批确认，不存在「拿 A 工具令牌执行 B」的单项混淆面。
     *
     * @return 校验通过的批次；失败返回 null
     */
    public PendingBatch consume(String token, Long userId, Long expectedConversationId) {
        if (token == null || token.isBlank()) {
            return null;
        }
        PendingBatch pb = pending.get(token);
        if (pb == null) {
            return null;
        }
        if (System.currentTimeMillis() - pb.createdAt() > BATCH_TTL_SECONDS * 1000L) {
            pending.remove(token);
            fireDecided(pb, "expired");
            return null;
        }
        if (pb.userId() == null || !pb.userId().equals(userId)) {
            return null;
        }
        if (expectedConversationId != null && !expectedConversationId.equals(pb.conversationId())) {
            return null;
        }
        pending.remove(token);
        fireDecided(pb, "allowed-once");
        return pb;
    }

    /**
     * 用户取消时作废批次。
     *
     * @return true 表示批次原本待确认、现已作废；批次不存在或已被处理返回 false
     */
    public boolean revoke(String token) {
        if (token != null) {
            PendingBatch pb = pending.remove(token);
            if (pb != null) {
                fireDecided(pb, "cancelled");
                return true;
            }
        }
        return false;
    }

    /** 批次是否仍待确认（没过期、没被确认、取消或作废）：对话结束时据此判断这一轮要不要挂起等续跑 */
    public boolean isPending(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        PendingBatch pb = pending.get(token);
        return pb != null && System.currentTimeMillis() - pb.createdAt() <= BATCH_TTL_SECONDS * 1000L;
    }

    private void purgeExpired() {
        pending.entrySet().removeIf(e -> {
            boolean expired = System.currentTimeMillis() - e.getValue().createdAt() > BATCH_TTL_SECONDS * 1000L;
            if (expired) {
                fireDecided(e.getValue(), "expired");
            }
            return expired;
        });
    }

    /** 简易 SecureRandom 持有者（与 AiConfirmService 同样的 256 位熵令牌） */
    private static class SecureRandomHolder {
        private final java.security.SecureRandom random = new java.security.SecureRandom();

        String token() {
            byte[] buf = new byte[32];
            random.nextBytes(buf);
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
        }
    }

    /** 供 AiService 组装批量卡 rows 用：展示每项的中文标题与参数明细，不把工具函数名直接呈现给用户 */
    public static List<Map<String, String>> mergeRows(List<BatchItem> items) {
        List<Map<String, String>> rows = new ArrayList<>();
        int idx = 1;
        for (BatchItem item : items) {
            String title = item.title() == null || item.title().isBlank() ? "写操作" : item.title().trim();
            rows.add(singleRow("操作 " + idx++, title));
            if (item.rows() != null) {
                rows.addAll(item.rows());
            }
        }
        return rows;
    }

    private static Map<String, String> singleRow(String key, String value) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("value", value == null ? "" : value);
        return m;
    }
}
