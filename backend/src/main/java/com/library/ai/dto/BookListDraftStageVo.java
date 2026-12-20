package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "AI 书单预览阅读线阶段")
public class BookListDraftStageVo {
    @Schema(description = "阶段名称")
    private String name;
    @Schema(description = "阶段阅读目标")
    private String goal;
    @Schema(description = "阶段内书目（按阅读顺序）")
    private List<BookListDraftItemVo> items = new ArrayList<>();
}
