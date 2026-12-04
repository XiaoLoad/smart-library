package com.library.common;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 通用 ID 请求体
 */
@Data
@Schema(description = "通用 ID 请求体")
public class IdRequest {
    @Schema(description = "记录主键 ID")
    private Long id;
}
