package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class BorrowApplyRequest {
    @Schema(description = "目标图书 ID")
    @NotNull(message = "图书ID不能为空")
    private Long bookId;
}
