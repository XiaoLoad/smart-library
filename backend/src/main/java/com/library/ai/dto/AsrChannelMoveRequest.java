package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * ASR 渠道排序请求：direction = -1 上移（提高优先级），1 下移（降低优先级）。
 */
@Data
@Schema(description = "ASR 渠道排序请求（管理员）")
public class AsrChannelMoveRequest {
    @Schema(description = "渠道 ID")
    @NotNull(message = "渠道 ID 不能为空")
    private Long id;
    @Schema(description = "移动方向：-1 上移（优先级升高） / 1 下移", example = "-1")
    @NotNull(message = "移动方向不能为空")
    private Integer direction;
}
