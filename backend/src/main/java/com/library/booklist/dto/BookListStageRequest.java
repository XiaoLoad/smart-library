package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "书单阅读线阶段入参")
public class BookListStageRequest {
    @Schema(description = "阶段名称")
    @Size(max = BookListLimits.STAGE_NAME_MAX_LEN, message = "阶段名称不能超过40字")
    private String name;
    @Schema(description = "阶段阅读目标")
    @Size(max = BookListLimits.STAGE_GOAL_MAX_LEN, message = "阶段目标不能超过200字")
    private String goal;
    @Schema(description = "阶段内书目（按阅读顺序）")
    @Valid
    @Size(max = BookListLimits.MAX_ITEMS_PER_LIST, message = "单个书单最多收录50本图书")
    private List<BookListItemRequest> items = new ArrayList<>();
}
