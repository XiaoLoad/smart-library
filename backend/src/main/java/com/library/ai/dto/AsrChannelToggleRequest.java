package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * ASR 渠道启用/停用请求。
 */
@Data
@Schema(description = "ASR 渠道启停请求（管理员）")
public class AsrChannelToggleRequest {
    @Schema(description = "渠道 ID")
    @NotNull(message = "渠道 ID 不能为空")
    private Long id;
    @Schema(description = "目标状态：true 启用 / false 停用", example = "true")
    @NotNull(message = "启用状态不能为空")
    private Boolean enabled;
}
