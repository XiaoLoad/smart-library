package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 归还请求（支持 id 或 borrowNo）
 */
@Data
@Schema(description = "归还请求")
public class BorrowReturnRequest {
    @Schema(description = "借阅记录 ID（与 borrowNo 二选一）")
    private Long id;
    @Schema(description = "借阅码（与 id 二选一）")
    private String borrowNo;
}
