package com.library.ai.chat.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Schema(description = "AI 对话消息")
public class AiMessage {
    @Schema(description = "消息 ID")
    private Long id;
    @Schema(description = "所属会话 ID")
    private Long conversationId;
    @Schema(description = "角色：user-用户，assistant-助手，system-系统")
    private String role;
    @Schema(description = "消息内容")
    private String content;
    /** 工具调用摘要：JSON 数组、按调用顺序记录工具名（如 ["queryMyBorrows","queryBooks"]） */
    @Schema(description = "工具调用摘要：JSON 数组，按调用顺序记录工具名（如 [\"queryMyBorrows\",\"queryBooks\"]）")
    private String toolSummary;
    /**
     * 工具快照数组：JSON（[{tool,type,data,createTime,anchor}]，仅含映射到可视化 type 的工具）。
     * 查询时点数据，前端据此重建历史消息的内联生成式卡片，并对历史卡片标注生成时间。
     * anchor 为卡片之前的正文字符数，即该卡片在回答中的位置（旧记录没有该字段，卡片排在正文上方）。
     */
    @Schema(description = "工具快照数组：JSON（[{tool,type,data,createTime,anchor}]），前端据此重建历史消息的内联卡片；anchor 为卡片之前的正文字符数")
    private String toolSnapshots;
    /**
     * 本轮引用的知识库来源：JSON 数组（[{sourceNo, docTitle, snippet}]）。
     * 知识库检索是工具调用，来源在对话过程中才产生，所以随助手消息一起落库；
     * 前端加载历史消息时据此重建可点击的引用角标。没有引用的消息为 NULL。
     */
    @Schema(description = "本轮引用的知识库来源：JSON 数组（[{sourceNo, docTitle, snippet}]），前端据此重建引用角标；没有引用时为空")
    private String ragSources;
    /**
     * 可见性：visible=正常渲染；hidden=系统机制消息（[系统回执]/[系统续跑]），
     * 仅落库供模型续跑上下文，前端不渲染（对齐 ZCode 的 internal 消息不进 UI）
     */
    @Schema(description = "可见性：visible-正常渲染，hidden-系统机制消息（前端不渲染）")
    private String visibility;
    /**
     * A2：同轮分支分组标识（编辑重发/重新生成产生的兄弟轮共享同一 key）。
     * 首轮为 NULL；同 key 的 user 消息互为兄弟分支，前端按 key 聚合出分支导航。
     */
    @Schema(description = "同轮分支分组标识（编辑重发/重新生成产生的兄弟轮共享同一 key）")
    private String groupKey;
    /** A2：分支激活态。1=当前激活（历史接口返回）；0=被切走的分支（数据保留） */
    @Schema(description = "分支激活态：1-当前激活，0-被切走的分支")
    private Integer active;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
