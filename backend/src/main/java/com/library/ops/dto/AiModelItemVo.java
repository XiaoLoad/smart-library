package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 上游可用模型项。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "上游可用模型项")
public class AiModelItemVo {
    @Schema(description = "模型标识（调用时使用）")
    private String id;
    @Schema(description = "模型展示名")
    private String name;
}
