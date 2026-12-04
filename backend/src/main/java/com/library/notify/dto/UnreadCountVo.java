package com.library.notify.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 未读通知数量。
 */
@Data
@Schema(description = "未读通知数量")
public class UnreadCountVo {
    @Schema(description = "未读通知条数")
    private int count;
}
