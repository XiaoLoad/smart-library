package com.library.ai.dto;

import com.library.ops.service.LibraryConfigService;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * RAG 配置与索引状态。
 */
@Data
@Schema(description = "RAG 配置与索引状态")
public class RagConfigVo {
    @Schema(description = "RAG 检索/切分参数")
    private LibraryConfigService.RagConfig config;
    @Schema(description = "索引是否就绪")
    private Boolean ready;
    @Schema(description = "已索引片段数")
    private Integer indexedSegmentCount;
}
