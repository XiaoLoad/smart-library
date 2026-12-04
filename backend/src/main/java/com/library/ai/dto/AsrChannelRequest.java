package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * ASR（语音识别）渠道新增/编辑请求。
 * <p>
 * 与 {@link AiChannelRequest} 同构；编辑时 apiKey 留空表示保留原 Key 不修改。
 * model 为可选项：DeepSeek 等服务商由服务端自动识别语种/模型，可留空；
 * OpenAI 兼容端点（/v1/audio/transcriptions）按服务商要求填写。
 */
@Data
@Schema(description = "ASR 语音识别渠道新增/编辑请求（管理员）")
public class AsrChannelRequest {
    @Schema(description = "渠道 ID（编辑时必传，新增时不传）")
    private Long id;
    @Schema(description = "渠道名称（便于管理员辨认）", example = "DeepSeek 语音渠道")
    @NotBlank(message = "渠道名称不能为空")
    private String name;
    @Schema(description = "转写接口完整地址（如 https://api.deepseek.com/v1/tools/asr）")
    @NotBlank(message = "接口地址不能为空")
    private String endpoint;
    @Schema(description = "API Key（新增时必填；编辑时留空表示保留原值；文档与响应中均不回显）")
    private String apiKey;
    @Schema(description = "模型名（OpenAI 兼容端点需要；DeepSeek 等可留空由服务端自动识别）")
    private String model;
    @Schema(description = "是否启用（新增时默认启用）", example = "true")
    private Boolean enabled;
}
