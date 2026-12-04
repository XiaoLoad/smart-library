package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * AI 渠道新增/编辑请求
 * <p>
 * 编辑时 apiKey 留空表示保留原 Key 不修改。
 */
@Data
@Schema(description = "AI 渠道新增/编辑请求（管理员）")
public class AiChannelRequest {
    @Schema(description = "渠道 ID（编辑时必传，新增时不传）")
    private Long id;
    @Schema(description = "渠道名称（便于管理员辨认）", example = "DeepSeek 主渠道")
    @NotBlank(message = "渠道名称不能为空")
    private String name;
    @Schema(description = "服务商类型（deepseek/openai/qwen/.../custom），仅用于默认地址推导与展示", example = "deepseek")
    private String provider;
    @Schema(description = "API Key（新增时必填；编辑时留空表示保留原值；文档与响应中均不回显）")
    private String apiKey;
    @Schema(description = "模型名（从服务商远程拉取或手动输入）", example = "deepseek-chat")
    @NotBlank(message = "模型不能为空")
    private String model;
    @Schema(description = "接口地址（OpenAI 兼容 chat/completions 地址或其 baseUrl）")
    @NotBlank(message = "接口地址不能为空")
    private String endpoint;
    @Schema(description = "是否启用（新增时默认启用）", example = "true")
    private Boolean enabled;
    @Schema(description = "是否开启深度思考（思维链），默认 false；仅思考型模型生效，开启后响应更慢、Token 消耗更高")
    private Boolean thinkingEnabled;
}
