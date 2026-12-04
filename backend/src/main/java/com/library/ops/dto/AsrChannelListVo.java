package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * ASR 渠道列表响应。
 */
@Data
@Schema(description = "ASR 渠道列表响应")
public class AsrChannelListVo {
    @Schema(description = "渠道列表（按 sort 升序）")
    private List<AsrChannelItemVo> list;
    @Schema(description = "当前生效渠道 ID（排序最前的启用渠道，可能为空）")
    private Long activeId;
}
