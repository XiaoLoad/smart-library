package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "向书单批量添加图书入参")
public class BookListAddItemsRequest {
    @Schema(description = "图书 ID 列表")
    @NotEmpty(message = "请选择要添加的图书")
    @Size(max = BookListLimits.MAX_ADD_BATCH, message = "一次最多添加20本图书")
    private List<@NotNull(message = "图书ID不能为空") Long> bookIds;
    @Schema(description = "目标阶段 ID；不传时加入第一个阶段")
    private Long stageId;
    @Schema(description = "新增书目的推荐理由（可选，最多 200 字）")
    @Size(max = BookListLimits.REASON_MAX_LEN, message = "推荐理由不能超过200字")
    private String reason;
}
