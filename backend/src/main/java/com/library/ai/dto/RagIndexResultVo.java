package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 索引重建结果。
 */
@Data
@Schema(description = "索引重建结果")
public class RagIndexResultVo {
    @Schema(description = "重建后的片段总数")
    private int segmentCount;
}
