package com.library.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * A2：AI 对话请求（含分支上下文）。
 */
@Data
public class AiChatRequest {
    @Schema(description = "会话 ID")
    @NotNull(message = "会话ID不能为空")
    private Long conversationId;

    /**
     * 消息内容：常规对话为用户输入；确认续跑（continuation=true）时为
     * 系统注入的引导语，落库标记为系统续跑而非用户发言。
     * <p>
     * 上限 8000 字：远超正常对话长度（提示词场景也足够），防止超长消息
     * 放大 token 成本与拖慢落库/记忆构建。
     */
    @Schema(description = "消息内容（≤8000 字）")
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 8000, message = "消息内容不能超过 8000 字")
    private String content;

    /**
     * M8 确认续跑标记：true 表示本轮由前端在授权确认成功后自动发起，
     * content 是系统注入的继续引导语。续跑消息不按用户发言展示，
     * 且受续跑次数上限约束（防确认循环）。
     */
    @Schema(description = "是否为授权确认后的自动续跑轮；true 时 content 为系统注入引导语，普通对话不传")
    private Boolean continuation;

    /**
     * A2：分支分组标识。编辑重发/重新生成产生的分支轮传入原轮的 group_key——
     * 新轮的 user/assistant 消息落库到该组，与兄弟分支共用分支导航；
     * 普通轮为 null（首轮，无分组）。
     */
    @Schema(description = "分支分组标识（编辑重发时传原轮 group_key，普通对话不传）")
    private String branchGroupKey;
}
