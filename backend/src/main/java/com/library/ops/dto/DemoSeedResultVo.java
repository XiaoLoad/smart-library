package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 演示数据生成结果（仅超级管理）。
 */
@Data
@Schema(description = "演示数据生成结果（仅超级管理）")
public class DemoSeedResultVo {

    @Schema(description = "本次生成的借阅记录 ID")
    private List<Long> borrowIds;

    @Schema(description = "本次生成的借阅单号")
    private List<String> borrowNos;

    @Schema(description = "成功条数")
    private int created;

    @Schema(description = "失败明细（单条失败不影响其余，如图书无库存）")
    private List<String> failures;
}
