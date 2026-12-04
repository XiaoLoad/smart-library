package com.library.ai.chat.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * M6a：AI Agent 运行轨迹。
 * <p>
 * 每次 Agent 对话落一条，用于管理端「Agent 运行日志」页展示与统计。
 * 既是工程完备度的体现，也为技术文档提供可量化的运行数据
 * （工具调用次数、人工授权次数、循环轮次、token 消耗等）。
 */
@Data
@Schema(description = "AI Agent 运行轨迹（管理端「Agent 运行日志」数据源）")
public class AiAgentTrace {
    @Schema(description = "轨迹 ID")
    private Long id;
    @Schema(description = "所属会话 ID")
    private Long conversationId;
    /** 轮次标识：同一会话内的一次「提问-回答」 */
    @Schema(description = "轮次标识：同一会话内的一次「提问-回答」")
    private String turnId;
    @Schema(description = "用户 ID")
    private Long userId;
    /** 用户类型：1=教师, 2=学生, 3=管理员 */
    @Schema(description = "用户类型：1-教师，2-学生，3-管理员")
    private Integer userType;
    /** 用户本轮提问（截断存储） */
    @Schema(description = "用户本轮提问（截断存储）")
    private String userQuery;
    /** 工具调用序列（JSON 数组，如 ["queryBooks","applyBorrow"]） */
    @Schema(description = "工具调用序列（JSON 数组，如 [\"queryBooks\",\"applyBorrow\"]）")
    private String toolSequence;
    /** 决策旁白摘要（JSON 数组，Agent 的规划轨迹） */
    @Schema(description = "决策旁白摘要（JSON 数组，Agent 的规划轨迹）")
    private String thoughtSummary;
    /**
     * B2：写操作授权审计事件对（JSON 数组，按时间序）。
     * 格式：["asked:applyBorrow", "decided:applyBorrow:allowed-once"]。
     * outcome 取值：allowed-once=确认通过 / rejected=拒绝 / cancelled=取消 /
     * expired=超时失效 / unavailable=裁决通道异常。管理端可完整回放授权链路。
     */
    @Schema(description = "写操作授权审计事件（JSON 数组，如 [\"asked:applyBorrow\",\"decided:applyBorrow:allowed-once\"]）")
    private String approvalAudit;
    /**
     * B4：渠道尝试审计（JSON 数组，按时间序）。
     * 格式：["try:0:渠道名", "fail:0:渠道名:错误摘要", "switched:0->1:下一渠道名", "final-error:错误摘要"]。
     * 管理端可回放本轮的渠道故障转移链路：哪个渠道失败、为何切换、最终用哪个渠道完成。
     */
    @Schema(description = "模型渠道尝试审计（JSON 数组，记录故障转移链路）")
    private String attemptAudit;
    /** 工具循环轮次（模型往返次数） */
    @Schema(description = "工具循环轮次（模型往返次数）")
    private Integer toolRounds;
    /** 工具调用总次数 */
    @Schema(description = "工具调用总次数")
    private Integer toolCount;
    /** 是否触发写操作授权门禁：1=是, 0=否 */
    @Schema(description = "是否触发写操作授权门禁：1-是，0-否")
    private Integer gateTriggered;
    /** 触发门禁的写工具名 */
    @Schema(description = "触发门禁的写工具名")
    private String gateTool;
    /** 是否触发循环超限降级：1=是, 0=否 */
    @Schema(description = "是否触发循环超限降级：1-是，0-否")
    private Integer degraded;
    @Schema(description = "提示词消耗 token 数")
    private Integer promptTokens;
    @Schema(description = "生成内容消耗 token 数")
    private Integer completionTokens;
    /** 本轮总耗时（毫秒） */
    @Schema(description = "本轮总耗时（毫秒）")
    private Long durationMs;
    /** success=正常完成, degraded=降级, error=异常 */
    @Schema(description = "执行状态：success-正常完成，degraded-降级，error-异常")
    private String status;
    @Schema(description = "异常信息（执行异常时记录）")
    private String errorMsg;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    /** 读者姓名（管理端列表联表带出，非表字段） */
    @Schema(description = "读者姓名（管理端列表联表带出，非表字段）")
    private String userRealName;
}
