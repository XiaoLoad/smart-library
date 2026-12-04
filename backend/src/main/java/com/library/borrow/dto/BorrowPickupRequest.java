package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.util.List;

/**
 * 取书请求（支持单个或批量）
 */
@Data
@Schema(description = "取书请求（管理员）")
public class BorrowPickupRequest {
    @Schema(description = "单个借阅码（与 borrowNos 二选一）")
    private String borrowNo;
    @Schema(description = "借阅码列表（与 borrowNo 二选一，批量取书）")
    private List<String> borrowNos;
}
