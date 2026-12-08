package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 授权卡决策回执（M9）：前端在用户对授权卡做出决策（确认/取消/过期）后回传，
 * 服务端把卡片决策态存入消息的快照通道，历史消息据此重建只读授权卡。
 * <p>
 * 安全性说明：本接口只做<b>展示层记录</b>，不执行任何写操作——真正的写操作
 * 只能由 /ai/confirm 按服务端保存的令牌参数执行，此处回传的 rows 等内容
 * 仅用于渲染历史卡片。
 */
@Data
@Schema(description = "授权卡决策回执（仅做展示层记录，不执行写操作）")
public class AiCardDecisionRequest {

    @Schema(description = "会话 ID")
    private Long conversationId;

    @Schema(description = "决策类型：confirmed 已确认 / cancelled 已取消 / expired 已过期", example = "confirmed")
    @NotBlank(message = "缺少决策类型")
    private String decision;

    @Schema(description = "授权令牌（取消决策时回传，服务端立即作废）")
    private String token;

    @Schema(description = "授权工具名（批量授权卡为空；单卡决策必传）")
    private String tool;

    /** 单卡决策必须有工具名；批量卡决策回执豁免 */
    @AssertTrue(message = "缺少工具名")
    public boolean isToolValid() {
        return Boolean.TRUE.equals(batch) || (tool != null && !tool.isBlank());
    }

    @Schema(description = "授权卡标题（历史卡片渲染用）")
    private String title;

    @Schema(description = "授权卡参数明细键值表（历史卡片渲染用）")
    private List<Map<String, String>> rows;

    @Schema(description = "是否为批量授权卡的决策回执", example = "false")
    private Boolean batch;

    @Schema(description = "授权卡在回答正文中的位置（定稿正文的字符偏移）。历史消息据此把只读授权卡排回原处，"
            + "没有则排在回答末尾", example = "128")
    private Integer anchor;
}
