package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * ASR 渠道列表项（apiKey 脱敏，仅返回是否已配置）。
 */
@Data
@Schema(description = "ASR 渠道列表项（apiKey 脱敏）")
public class AsrChannelItemVo {
    @Schema(description = "渠道 ID")
    private Long id;
    @Schema(description = "渠道名称")
    private String name;
    @Schema(description = "转写接口完整地址")
    private String endpoint;
    @Schema(description = "模型名（可空）")
    private String model;
    @Schema(description = "是否启用")
    private Boolean enabled;
    @Schema(description = "排序值，越小优先级越高")
    private Integer sort;
    @Schema(description = "是否已配置 API Key（不返回 Key 本身）")
    private Boolean apiKeySet;
    @Schema(description = "是否为当前生效渠道")
    private Boolean active;
}
