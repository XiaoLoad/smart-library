package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 取消借阅请求(支持 ID 或 BorrowNo)
 */
@Data
@Schema(description = "取消借阅请求")
public class BorrowCancelRequest {
    @Schema(description = "借阅记录 ID (与 borrowNo 二选一)")
    private Long id;
    @Schema(description = "借阅码 (与 id 二选一)")
    private String borrowNo;
    @Schema(description = "取消原因 (可空，不超过 50 字，写入记录备注)")
    private String reason;
}
