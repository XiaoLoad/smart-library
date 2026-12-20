package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "阅读线阶段与阶段内顺序入参")
public class BookListStageOrderRequest {
    @Schema(description = "阶段 ID（必须是当前书单已有阶段）")
    @NotNull(message = "阶段ID不能为空")
    private Long stageId;
    @Schema(description = "阶段名称")
    @Size(max = BookListLimits.STAGE_NAME_MAX_LEN, message = "阶段名称不能超过40字")
    private String name;
    @Schema(description = "阶段阅读目标")
    @Size(max = BookListLimits.STAGE_GOAL_MAX_LEN, message = "阶段目标不能超过200字")
    private String goal;
    @Schema(description = "阶段内条目 ID 顺序（可跨阶段移动，但必须覆盖书单全部条目）")
    private List<Long> itemIds = new ArrayList<>();
}
