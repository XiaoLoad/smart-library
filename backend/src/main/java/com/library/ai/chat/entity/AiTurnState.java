package com.library.ai.chat.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 授权续跑的轮次状态：一轮对话结束时仍有待确认的授权，就把它挂起并保存本轮记忆，
 * 用户处理完授权后据此恢复（见 AiTurnStateService）。
 */
@Data
@Schema(description = "被挂起的对话轮次：保存本轮记忆，供授权处理完后续跑")
public class AiTurnState {
    @Schema(description = "自增主键")
    private Long id;
    @Schema(description = "轮次标识（与运行轨迹的 turnId 相同）")
    private String turnId;
    @Schema(description = "会话 ID")
    private Long conversationId;
    @Schema(description = "发起用户 ID")
    private Long userId;
    @Schema(description = "本轮的分支分组标识")
    private String groupKey;
    @Schema(description = "本轮用户消息的 id：续跑记忆从它开始")
    private Long baseMessageId;
    @Schema(description = "本轮最后一条落库消息的 id：之后的系统回执在续跑时补进记忆")
    private Long lastMessageId;
    @Schema(description = "这条任务链上已经续跑过的次数")
    private Integer chainDepth;
    @Schema(description = "挂起时仍待确认的授权数")
    private Integer pendingCount;
    @Schema(description = "本轮用户提问（截断存储）")
    private String userQuery;
    @Schema(description = "本轮的消息列表（含工具调用与结果），JSON")
    private String messagesJson;
    @Schema(description = "suspended=待续跑，resumed=已续跑")
    private String status;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
