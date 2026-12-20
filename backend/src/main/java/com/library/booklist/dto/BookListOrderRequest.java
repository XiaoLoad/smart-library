package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Schema(description = "调整书单阅读线与顺序入参")
public class BookListOrderRequest {
    @Schema(description = "全部阶段及阶段内条目顺序")
    @NotEmpty(message = "阶段列表不能为空")
    @Size(max = BookListLimits.MAX_STAGES_PER_LIST, message = "阶段数不能超过6个")
    @Valid
    private List<BookListStageOrderRequest> stages = new ArrayList<>();
}
