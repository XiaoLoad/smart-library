package com.library.booklist.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "书单阅读线阶段")
public class BookListStageVo {
    @Schema(description = "阶段 ID")
    private Long id;
    @Schema(description = "阶段名称")
    private String name;
    @Schema(description = "阶段阅读目标")
    private String goal;
    @Schema(description = "阶段顺序")
    private Integer sortOrder;
    @Schema(description = "阶段内书目（按阅读顺序）")
    private List<BookListItemVo> items = new ArrayList<>();
}
