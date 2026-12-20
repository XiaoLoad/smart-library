package com.library.booklist.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "批量添加图书结果")
public class BookListAddResultVo {
    @Schema(description = "实际新增本数")
    private Integer addedCount;
    @Schema(description = "已在书单中而跳过的图书 ID")
    private List<Long> skippedBookIds = new ArrayList<>();
    @Schema(description = "本次新增中读者历史上已读完的图书 ID（会直接计入完成）")
    private List<Long> alreadyReadBookIds = new ArrayList<>();
}
