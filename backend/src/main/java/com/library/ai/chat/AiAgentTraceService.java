package com.library.ai.chat;

import com.library.ai.chat.entity.AiAgentTrace;
import com.library.ai.chat.mapper.AiAgentTraceMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * M6a：Agent 运行轨迹服务。
 * <p>
 * 每次 Agent 对话结束（正常完成 / 用户停止 / 降级 / 异常）落一条轨迹，记录工具序列、
 * 决策旁白、循环轮次、耗时、token 用量与安全事件（门禁触发、循环降级）。
 * <p>
 * 埋点失败绝不影响主流程——轨迹是观测手段，不能因为写库失败而让用户对话出错。
 */
@Service
public class AiAgentTraceService {

    @Autowired
    private AiAgentTraceMapper traceMapper;

    /** 一次对话的轨迹收集器：随对话生命周期累积，结束时落库 */
    public static class Collector {
        private final Long conversationId;
        private final Long userId;
        private final Integer userType;
        private final String userQuery;
        private final String turnId = UUID.randomUUID().toString();
        private final java.util.List<String> toolSequence = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final java.util.List<String> thoughtSummary = new java.util.concurrent.CopyOnWriteArrayList<>();
        /**
         * B2：授权审计事件对（对齐 harness 的 approval/asked + approval/decided）。
         * 每项格式 "asked:toolName" / "decided:toolName:outcome"，
         * 按时间顺序落 JSON 数组，管理端可完整回放授权链路。
         */
        private final java.util.List<String> approvalAudit = new java.util.concurrent.CopyOnWriteArrayList<>();
        /**
         * B4：渠道尝试审计事件序（对齐 harness 的 attempt 留痕）。
         * 每项格式 "try:idx:渠道名" / "fail:idx:渠道名:错误摘要" / "switched:idx->next:渠道名"
         * / "final-error:错误摘要"，按时间顺序落 JSON 数组，管理端可回放故障转移链路。
         */
        private final java.util.List<String> attemptAudit = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final long startAt = System.currentTimeMillis();
        private volatile boolean gateTriggered = false;
        private volatile String gateTool = null;
        private volatile boolean degraded = false;
        /** 用户中途点了「停止生成」：与异常、降级区分开，轨迹页单独一类 */
        private volatile boolean cancelled = false;
        private volatile Integer promptTokens = null;
        private volatile Integer completionTokens = null;
        private volatile String errorMsg = null;
        /** 实际工具循环轮次：由 AiService 在对话结束时回写（框架口径），未回写时为 0 */
        private volatile int toolRounds = 0;

        public Collector(Long conversationId, Long userId, Integer userType, String userQuery) {
            this.conversationId = conversationId;
            this.userId = userId;
            this.userType = userType;
            this.userQuery = userQuery;
        }

        public void recordTool(String name) {
            if (name != null && !name.isBlank()) {
                toolSequence.add(name);
            }
        }

        public void recordThought(String text) {
            if (text != null && !text.isBlank()) {
                thoughtSummary.add(text);
            }
        }

        /** B2：授权请求已发起（asked 事件） */
        public void recordApprovalAsked(String toolName) {
            if (toolName != null && !toolName.isBlank()) {
                approvalAudit.add("asked:" + toolName);
            }
        }

        /** B2：授权已裁决（decided 事件，outcome = allowed-once/rejected/cancelled/expired/unavailable） */
        public void recordApprovalDecided(String toolName, String outcome) {
            if (toolName != null && !toolName.isBlank() && outcome != null && !outcome.isBlank()) {
                approvalAudit.add(decidedEntry(toolName, outcome));
            }
        }

        /** decided 事件在轨迹里的条目；流结束后补录到轨迹行的条目（见 appendApprovalDecided）必须与它同格式 */
        static String decidedEntry(String toolName, String outcome) {
            return "decided:" + toolName + ":" + outcome;
        }

        public List<String> getApprovalAudit() {
            return approvalAudit;
        }

        /**
         * B4：记录一次渠道尝试事件。
         *
         * @param event 完整事件文本（如 "try:0:DeepSeek"、"fail:0:硅基流动:429"、"final-error:超时"）
         */
        public void recordAttempt(String event) {
            if (event != null && !event.isBlank()) {
                attemptAudit.add(event);
            }
        }

        public List<String> getAttemptAudit() {
            return attemptAudit;
        }

        public void markGate(String toolName) {
            this.gateTriggered = true;
            this.gateTool = toolName;
        }

        public void markDegraded() {
            this.degraded = true;
        }

        public void markCancelled() {
            this.cancelled = true;
        }

        public void markError(String msg) {
            this.errorMsg = msg == null ? null : (msg.length() > 500 ? msg.substring(0, 500) : msg);
        }

        public void setTokenUsage(Integer prompt, Integer completion) {
            this.promptTokens = prompt;
            this.completionTokens = completion;
        }

        /** 回写实际工具循环轮次（框架口径的计数，见 AiService#chat 的 toolRounds） */
        public void setToolRounds(int rounds) {
            this.toolRounds = rounds;
        }

        public int getToolRounds() {
            return toolRounds;
        }

        /** 本轮唯一标识（decided 补录按它定位已落库的轨迹行） */
        public String getTurnId() {
            return turnId;
        }

        public List<String> getToolSequence() {
            return toolSequence;
        }

        public List<String> getThoughtSummary() {
            return thoughtSummary;
        }

        public boolean isGateTriggered() {
            return gateTriggered;
        }

        public String getGateTool() {
            return gateTool;
        }

        public boolean isDegraded() {
            return degraded;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public long getDurationMs() {
            return System.currentTimeMillis() - startAt;
        }
    }

    /**
     * 新建收集器。
     */
    public Collector newCollector(Long conversationId, Long userId, Integer userType, String userQuery) {
        String q = userQuery == null ? null : (userQuery.length() > 500 ? userQuery.substring(0, 500) : userQuery);
        return new Collector(conversationId, userId, userType, q);
    }

    /**
     * 落库轨迹。任何异常都吞掉——观测失败不影响主流程。
     */
    public void save(Collector c) {
        if (c == null) {
            return;
        }
        try {
            AiAgentTrace t = new AiAgentTrace();
            t.setConversationId(c.conversationId);
            t.setTurnId(c.turnId);
            t.setUserId(c.userId);
            t.setUserType(c.userType);
            t.setUserQuery(c.userQuery);
            t.setToolSequence(toJsonArray(c.toolSequence));
            t.setThoughtSummary(toJsonArray(c.thoughtSummary));
            t.setApprovalAudit(toJsonArray(c.getApprovalAudit()));
            t.setAttemptAudit(toJsonArray(c.getAttemptAudit()));
            // 轮次取实际框架计数（至少 1：用到工具即视为 1 轮），工具数仍按工具调用次数
            t.setToolRounds(Math.max(1, c.getToolRounds()));
            t.setToolCount(c.toolSequence.size());
            t.setGateTriggered(c.isGateTriggered() ? 1 : 0);
            t.setGateTool(c.getGateTool());
            t.setDegraded(c.isDegraded() ? 1 : 0);
            t.setPromptTokens(c.promptTokens);
            t.setCompletionTokens(c.completionTokens);
            t.setDurationMs(c.getDurationMs());
            // 状态优先级：异常 > 用户停止 > 降级 > 正常
            String status = "success";
            if (c.errorMsg != null) {
                status = "error";
            } else if (c.isCancelled()) {
                status = "cancelled";
            } else if (c.isDegraded()) {
                status = "degraded";
            }
            t.setStatus(status);
            t.setErrorMsg(c.errorMsg);
            t.setCreateTime(LocalDateTime.now());
            traceMapper.insert(t);
        } catch (Exception e) {
            // 轨迹写入失败不影响对话
        }
    }

    /**
     * B2：向已落库的轨迹补录一条授权裁决（decided）。
     * <p>
     * 用户点授权卡通常发生在流结束、轨迹已落库之后，此时内存收集器已不再被读取——
     * 裁决结果按 turnId 直接 UPDATE 到 DB 行上，条目格式与收集器记下的一致。
     * 流还在跑时轨迹行尚未落库，更新影响 0 行：那时的裁决由收集器记下、随轨迹一起落库，
     * 所以确认服务对流内、流外的裁决一律调这里，不会重复记录。
     * 查询不到该轮轨迹、或写入出错时静默跳过——审计补录失败不影响确认主流程。
     */
    public void appendApprovalDecided(String turnId, String toolName, String outcome) {
        if (turnId == null || turnId.isBlank() || toolName == null || toolName.isBlank()
                || outcome == null || outcome.isBlank()) {
            return;
        }
        try {
            traceMapper.appendApprovalAudit(turnId, Collector.decidedEntry(toolName, outcome));
        } catch (Exception e) {
            // 审计补录失败不影响确认主流程
        }
    }

    /** 把字符串列表序列化为 JSON 数组文本 */
    private String toJsonArray(List<String> list) {
        if (list == null || list.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(list.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append(']').toString();
    }

    // —— 管理端查询 ——

    public List<AiAgentTrace> page(int offset, int limit, String status, String keyword) {
        return traceMapper.selectPage(offset, limit, status, keyword);
    }

    public int count(String status, String keyword) {
        return traceMapper.countAll(status, keyword);
    }

    public AiAgentTrace get(Long id) {
        return traceMapper.selectById(id);
    }

    public Map<String, Object> summary() {
        return traceMapper.selectSummary();
    }
}
