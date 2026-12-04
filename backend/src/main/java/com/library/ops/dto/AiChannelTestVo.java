package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * AI 渠道连通性测试结果。
 */
@Data
@Schema(description = "AI 渠道连通性测试结果")
public class AiChannelTestVo {
    @Schema(description = "服务商返回的可用模型列表")
    private List<AiModelItemVo> list;
    @Schema(description = "可用模型数量")
    private Integer total;
}
