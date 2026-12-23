package com.library.ops.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 演示数据清理结果（仅超级管理）。
 */
@Data
@Schema(description = "演示数据清理结果（仅超级管理）")
public class DemoClearResultVo {

    @Schema(description = "删除的借阅记录条数")
    private int removedBorrows;

    @Schema(description = "删除的罚款条数")
    private int removedFines;

    @Schema(description = "回增库存的条数（在借态记录归还库存）")
    private int restoredStock;

    @Schema(description = "跳过的记录（非演示数据或库存恢复异常，正常应为空）")
    private List<String> skipped;
}
