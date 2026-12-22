package com.library.ai.confirm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.AiAgentTraceService;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.library.ai.chat.AiService;

/**
 * 写操作授权令牌服务：生成、校验、一次性消费 confirmToken。
 * <p>
 * <b>令牌模型</b>：用户点「确认办理」时，客户端只回传一个不透明的 token，
 * <b>不回传工具参数</b>。服务端从令牌中取出原始参数执行——因此参数不可能被客户端篡改。
 * 这条设计比「客户端回传参数 + 服务端校验」更安全：篡改在传输链路上就没有可乘之机。
 * <p>
 * <b>令牌绑定六要素</b>：用户 ID、会话 ID、工具名、参数摘要、创建时间、一次性标记。
 * 校验时任一项不符即拒绝，防止令牌被用于其他用户/会话/工具，或被重放。
 * <p>
 * <b>存储选型</b>：当前用内存 {@link ConcurrentHashMap}。项目为单实例部署，够用。
 * 若后续多实例部署，需换成 Redis（用 TTL 实现过期）——这一取舍会在技术文档中说明。
 */
@Slf4j
@Service
public class AiConfirmService {

    /** 令牌有效期（秒）：超过即失效，需用户重新发起 */
    public static final long TOKEN_TTL_SECONDS = 60L;

    /** 令牌摘要标识，便于日志排查 */
    private static final String TOKEN_PREFIX = "cfm_";

    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper objectMapper;
    private final AiAgentTraceService traceService;

    /** 待确认的授权请求：token → 请求体 */
    private final Map<String, PendingConfirm> pending = new ConcurrentHashMap<>();

    public AiConfirmService(ObjectMapper objectMapper, AiAgentTraceService traceService) {
        this.objectMapper = objectMapper;
        this.traceService = traceService;
    }

    /**
     * 授权请求：令牌对应的原始调用信息。
     *
     * @param token        不透明令牌（客户端持有）
     * @param userId       发起授权的用户 ID
     * @param conversationId 所属会话 ID
     * @param turnId       签发时所在的那一轮对话（轨迹的 turnId）；「本轮同类一并确认」只认它，不跨轮
     * @param toolName     待执行的写工具名
     * @param args         工具参数（服务端保存，客户端无法篡改）
     * @param argsDigest   参数摘要（用于二次校验，防止存储被意外篡改）
     * @param title        授权卡标题
     * @param rows         授权卡参数明细
     * @param createdAt    创建时间戳（毫秒）
     */
    public record PendingConfirm(String token, Long userId, Long conversationId, String turnId,
                                 String toolName, Map<String, Object> args,
                                 String argsDigest, String title,
                                 List<Map<String, String>> rows, long createdAt) {
    }

    /**
     * 授权审计回调（B2 fail-closed 补强，对齐 harness 的 approval/asked + approval/decided
     * 审计事件对）：授权卡签发记 asked，用户/系统做出裁决记 decided。
     * 只覆盖「流还在跑」的阶段：由 AiService 注入，把事件记进当轮的内存收集器。
     * 流结束后的裁决走 {@link AiAgentTraceService#appendApprovalDecided}（见 {@link #fireDecided}）。
     */
    public interface ApprovalAuditListener {
        /** 授权请求已发起（asked） */
        void onAsked(String token, String toolName);

        /**
         * 授权已裁决（decided）。
         *
         * @param turnId 签发这张卡的轮次（轨迹的 turnId）；监听器据此只认本轮签发的授权
         * @param outcome allowed-once=确认通过并消费 / rejected=用户或系统拒绝 /
         *                cancelled=主动作废 / expired=超时失效 / unavailable=裁决通道异常
         */
        void onDecided(String turnId, String token, String toolName, String outcome);
    }

    /**
     * 审计监听器按会话隔离登记（多会话并行流支持）。
     * <p>
     * 曾经的实现是单例 volatile 字段 + setAuditListener 覆盖式注入——两路会话流并行时，
     * 后发起的对话会覆盖先前的监听器，asked/decided 审计事件就会记到错误会话的轨迹里。
     * 改为按 conversationId 登记，同会话新一轮覆盖旧轮（令牌归属单会话，同会话串行）。
     */
    private final Map<Long, ApprovalAuditListener> auditListeners = new ConcurrentHashMap<>();

    /** 注入审计回调（AiService 每轮对话时按会话绑定到当轮轨迹收集器） */
    public void setAuditListener(Long conversationId, ApprovalAuditListener listener) {
        if (conversationId != null) {
            auditListeners.put(conversationId, listener);
        }
    }

    /** 本轮轨迹落库后移除审计回调（AiService 调用），避免监听器集合随会话累积泄漏 */
    public void clearAuditListener(Long conversationId) {
        if (conversationId != null) {
            auditListeners.remove(conversationId);
        }
    }

    private void fireAsked(String token, Long conversationId, String toolName) {
        ApprovalAuditListener l = conversationId == null ? null : auditListeners.get(conversationId);
        if (l != null) {
            try {
                l.onAsked(token, toolName);
            } catch (Exception e) {
                log.debug("[confirm] asked 审计回调失败: {}", e.getMessage());
            }
        }
    }

    /**
     * 裁决分两条通道记录。用户点授权卡多半发生在流结束、监听器已被解除之后，
     * 所以落库补录不经过监听器，按令牌签发时的轮次直接追加到轨迹行；
     * 监听器只负责流内的裁决（记进内存收集器，随轨迹一起落库）。
     * 流内的补录更新不到尚未落库的轨迹行，两条通道不会重复记录。
     */
    private void fireDecided(PendingConfirm pc, String outcome) {
        traceService.appendApprovalDecided(pc.turnId(), pc.toolName(), outcome);
        ApprovalAuditListener l = pc.conversationId() == null ? null : auditListeners.get(pc.conversationId());
        if (l != null) {
            try {
                l.onDecided(pc.turnId(), pc.token(), pc.toolName(), outcome);
            } catch (Exception e) {
                log.debug("[confirm] decided 审计回调失败: {}", e.getMessage());
            }
        }
    }

    /**
     * 生成授权令牌并登记待确认请求。
     *
     * @param userId         发起用户
     * @param conversationId 会话 ID
     * @param turnId         本轮对话标识（轨迹的 turnId），「本轮同类一并确认」按它圈定范围
     * @param toolName       写工具名
     * @param args           工具参数
     * @param title          授权卡标题
     * @param rows           授权卡参数明细
     * @return 不透明令牌（客户端只需回传它）
     */
    public String issue(Long userId, Long conversationId, String turnId, String toolName,
                        Map<String, Object> args, String title,
                        List<Map<String, String>> rows) {
        purgeExpired();
        // 容量兜底：过期清理后仍堆积过多待确认请求（正常业务远达不到），
        // 说明遭遇刷接口/异常流量，直接拒绝新的授权请求保护内存
        if (pending.size() >= 1000) {
            throw new BusinessException(429, "授权请求过多，请稍后再试");
        }
        String token = TOKEN_PREFIX + randomToken();
        // 先固化参数副本，再对副本算摘要：
        // Map.copyOf 的迭代顺序与原 Map 可能不同，若摘要基于原 Map 计算、
        // 校验时基于副本计算，JSON 序列化结果会不一致，导致合法确认被误判为篡改。
        // 这里用 TreeMap 做规范化排序，保证「同一组参数」在任何时候序列化结果一致。
        Map<String, Object> frozen = args == null
                ? Map.of()
                : new java.util.TreeMap<>(args);
        String digest = digest(frozen);
        pending.put(token, new PendingConfirm(token, userId, conversationId, turnId, toolName,
                frozen, digest, title, rows,
                System.currentTimeMillis()));
        // B2：asked 审计——授权请求已发起（asked/decided 事件对的前半）
        fireAsked(token, conversationId, toolName);
        return token;
    }

    /**
     * 校验并消费令牌：一次性消费，成功后令牌立即失效。
     * <p>
     * 校验项：存在性、有效期、用户身份、会话归属、工具名、参数摘要。
     * <p>
     * <b>关于消费时机</b>：仅在「用户身份匹配」时才移除令牌。
     * 若在校验用户身份前就移除，跨用户盗用尝试会把令牌烧掉，导致 rightful 用户也无法确认——
     * 这等于给攻击者一个「拒绝服务」的手段。身份不匹配时保留令牌 rightful 用户仍可正常使用。
     *
     * @param token 客户端回传的令牌
     * @param userId 当前登录用户
     * @param expectedTool 期望执行的工具名（防止拿 A 工具的令牌去执行 B 工具）
     * @param expectedConversationId 当前会话 ID（防止令牌跨会话重放；传 null 跳过校验）
     * @return 校验通过的授权请求；失败返回 null
     */
    public PendingConfirm consume(String token, Long userId, String expectedTool, Long expectedConversationId) {
        if (token == null || token.isBlank()) {
            return null;
        }
        PendingConfirm pc = pending.get(token);
        if (pc == null) {
            log.warn("[confirm] 令牌不存在: {}", token);
            return null;
        }
        // 过期：直接清除（无价值了）
        if (isExpired(pc.createdAt())) {
            log.warn("[confirm] 令牌已过期: {}", token);
            pending.remove(token);
            fireDecided(pc, "expired");
            return null;
        }
        // 用户身份不匹配：拒绝但不消费，让 rightful 用户仍能确认
        if (pc.userId() == null || !pc.userId().equals(userId)) {
            log.warn("[confirm] 用户不匹配: tokenUser={} curUser={}", pc.userId(), userId);
            return null;
        }
        // 会话归属不匹配：拒绝但不消费，防止令牌被拿到其他会话中重放
        if (expectedConversationId != null && !expectedConversationId.equals(pc.conversationId())) {
            log.warn("[confirm] 会话不匹配: tokenConv={} curConv={}", pc.conversationId(), expectedConversationId);
            return null;
        }
        // 工具名不匹配：拒绝但不消费（可能是前端传错工具名，不应让 rightful 用户丢失授权）
        if (expectedTool != null && !expectedTool.equals(pc.toolName())) {
            log.warn("[confirm] 工具不匹配: expected={} actual={}", expectedTool, pc.toolName());
            return null;
        }
        // 参数摘要二次校验：防止存储侧数据被意外篡改
        if (!pc.argsDigest().equals(digest(pc.args()))) {
            log.warn("[confirm] 参数摘要不匹配，疑似存储被篡改");
            return null;
        }
        // 走到这里说明本次消费合法，移除令牌实现一次性语义。
        // 用「值匹配才移除」而不是先校验再删：「本轮同类一并确认」执行期间用户又点了其中一张卡，
        // 两个请求会同时通过上面的校验，只有一个能移除成功，另一个拿不到授权——写操作不会执行两次
        if (!pending.remove(token, pc)) {
            log.warn("[confirm] 令牌已被并发消费: {}", token);
            return null;
        }
        fireDecided(pc, "allowed-once");
        return pc;
    }

    /**
     * 「本轮其余同类授权一并确认」：取出并消费同一轮、同一工具、仍待确认的其余授权。
     * <p>
     * 只认签发时记下的 turnId：同一轮里弹出的卡用户都看得见，被一并确认的都在眼前；
     * 不跨轮、不跨工具。主令牌由调用方先行消费，此时已不在待确认表里，不会被重复取出。
     * 逐个走 {@link #consume} 的同一套校验（一次性、用户、会话、工具、摘要），
     * 期间被用户单独点掉或已过期的兄弟令牌取不到，如实跳过。
     *
     * @param turnId        主授权所在的那一轮
     * @param userId        当前登录用户
     * @param toolName      与主授权相同的工具名
     * @param conversationId 当前会话 ID
     * @return 实际消费成功的兄弟授权；没有则返回空列表
     */
    public List<PendingConfirm> consumeSiblings(String turnId, Long userId, String toolName,
                                                Long conversationId) {
        List<PendingConfirm> siblings = new ArrayList<>();
        if (turnId == null || turnId.isBlank() || toolName == null) {
            return siblings;
        }
        // 先抄一份令牌清单再逐个消费：consume 会改动 pending，边遍历边删会漏项
        List<String> tokens = new ArrayList<>();
        for (PendingConfirm pc : pending.values()) {
            if (turnId.equals(pc.turnId()) && toolName.equals(pc.toolName())) {
                tokens.add(pc.token());
            }
        }
        for (String token : tokens) {
            PendingConfirm pc = consume(token, userId, toolName, conversationId);
            if (pc != null) {
                siblings.add(pc);
            }
        }
        return siblings;
    }

    /**
     * 主动作废令牌（用户点击「取消」时调用，令牌立即失效）。
     *
     * @param token 令牌
     * @return true 表示令牌原本待确认、现已作废；令牌不存在或已被处理返回 false
     */
    public boolean revoke(String token) {
        if (token != null) {
            PendingConfirm pc = pending.remove(token);
            if (pc != null) {
                fireDecided(pc, "cancelled");
                return true;
            }
        }
        return false;
    }

    /**
     * 某一轮仍待确认的授权数：对话结束时有待确认的授权，这一轮就要挂起等续跑（见 AiTurnStateService）。
     * 已过期但还没被清理的令牌不算。
     */
    public int countPendingTurn(String turnId) {
        if (turnId == null || turnId.isBlank()) {
            return 0;
        }
        int count = 0;
        for (PendingConfirm pc : pending.values()) {
            if (turnId.equals(pc.turnId()) && !isExpired(pc.createdAt())) {
                count++;
            }
        }
        return count;
    }

    /**
     * 作废某一轮签发的全部待确认授权（用户停止生成时调用）。
     * <p>
     * 不作废的话，这些令牌在有效期内仍会被 pendingInteractions 恢复成可点击的待确认卡，
     * 用户已经停下的那一轮里的操作还能被执行。
     */
    public void revokeTurn(String turnId) {
        if (turnId == null || turnId.isBlank()) {
            return;
        }
        // 先抄一份再逐个作废：revoke 会改动 pending，边遍历边删会漏项
        List<String> tokens = new ArrayList<>();
        for (PendingConfirm pc : pending.values()) {
            if (turnId.equals(pc.turnId())) {
                tokens.add(pc.token());
            }
        }
        for (String token : tokens) {
            revoke(token);
        }
    }

    /**
     * M10：列出会话当前仍待确认的授权请求（对齐 ZCode pendingInteractions）。
     * <p>
     * 刷新/切页面回来时前端据此恢复「等待确认」卡片。过期令牌顺带清理。
     * 仅返回属于该用户的请求，防跨用户探测。
     */
    public List<PendingConfirm> listPending(Long conversationId, Long userId) {
        purgeExpired();
        List<PendingConfirm> out = new java.util.ArrayList<>();
        for (PendingConfirm pc : pending.values()) {
            if (conversationId.equals(pc.conversationId()) && userId.equals(pc.userId())) {
                out.add(pc);
            }
        }
        out.sort(java.util.Comparator.comparingLong(PendingConfirm::createdAt));
        return out;
    }

    /** 令牌是否已过期 */
    private boolean isExpired(long createdAt) {
        return System.currentTimeMillis() - createdAt > TOKEN_TTL_SECONDS * 1000L;
    }

    /** 剩余有效秒数（下限 0）：pendingInteractions 返回给前端做倒计时镜像 */
    public long remainingSeconds(long createdAt) {
        long remainMs = createdAt + TOKEN_TTL_SECONDS * 1000L - System.currentTimeMillis();
        return Math.max(0, remainMs / 1000L);
    }

    /**
     * 清理过期令牌，避免内存无限增长。
     * <p>
     * B2：清理时补 decided=expired 审计，保证 asked/decided 成对，
     * 不出现「asked 之后再无下文」的悬空审计记录。
     */
    private void purgeExpired() {
        pending.entrySet().removeIf(e -> {
            if (!isExpired(e.getValue().createdAt())) {
                return false;
            }
            fireDecided(e.getValue(), "expired");
            return true;
        });
    }

    /**
     * 定时清理过期令牌：issue 内的 purgeExpired 只在发令牌时被动触发，
     * 若长时间无人发起新授权，已过期的令牌仍会滞留内存，这里兜底周期清理。
     */
    @Scheduled(fixedDelay = 60000)
    public void scheduledPurge() {
        purgeExpired();
    }

    /** 生成随机令牌主体（256 位熵） */
    private String randomToken() {
        byte[] buf = new byte[32];
        random.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /**
     * 计算参数摘要：用于检测参数是否被改动。
     * <p>
     * 用 SHA-256 而非可读摘要，是为了让摘要本身不可反推参数内容。
     */
    private String digest(Map<String, Object> args) {
        try {
            String json = objectMapper.writeValueAsString(args == null ? Map.of() : args);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // 摘要计算失败时退化为空摘要（此时放弃二次校验，仍有其他校验项兜底）
            return "";
        }
    }
}
