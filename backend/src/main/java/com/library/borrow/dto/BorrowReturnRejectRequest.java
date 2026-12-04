package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 驳回归还申请请求
 */
@Data
public class BorrowReturnRejectRequest {

    @Schema(description = "借阅记录 ID（与 borrowNo 二选一）")
    private Long id;

    @Schema(description = "借阅码（与 id 二选一）")
    private String borrowNo;

    @Schema(description = "驳回原因（如 图书缺失/污损），写入记录备注")
    private String reason;
}
