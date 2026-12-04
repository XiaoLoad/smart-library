package com.library.ops.dto;

import com.library.notify.entity.NotificationLog;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 通知发送日志分页结果。
 */
@Data
@Schema(description = "通知发送日志分页结果")
public class NotificationLogPageVo {
    @Schema(description = "当前页日志列表")
    private List<NotificationLog> list;
    @Schema(description = "符合条件的总条数")
    private long total;
    @Schema(description = "当前页码（从 1 开始）")
    private int page;
    @Schema(description = "每页条数")
    private int size;
}
