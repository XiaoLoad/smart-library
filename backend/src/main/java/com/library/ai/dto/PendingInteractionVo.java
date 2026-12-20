package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 会话待确认的授权请求项。
 */
@Data
@Schema(description = "会话待确认的授权请求项")
public class PendingInteractionVo {
    @Schema(description = "一次性授权令牌")
    private String token;
    @Schema(description = "待执行工具名")
    private String tool;
    @Schema(description = "授权卡标题")
    private String title;
    @Schema(description = "授权卡数据行（各工具结构不同）")
    private List<Map<String, String>> rows;
    @Schema(description = "令牌剩余有效秒数")
    private Integer ttlSeconds;
    @Schema(description = "签发时间（毫秒时间戳）")
    private Long createdAt;
    @Schema(description = "签发这张卡的轮次标识：授权全部处理完后凭它发起续跑")
    private String turnId;
}
