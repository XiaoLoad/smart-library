package com.library.notify.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Schema(description = "站内信通知")
public class Notification {
    @Schema(description = "通知 ID")
    private Long id;
    @Schema(description = "接收用户 ID")
    private Long userId;
    @Schema(description = "通知类型：1-系统通知，2-借阅提醒")
    private Integer type;
    @Schema(description = "通知标题")
    private String title;
    @Schema(description = "通知内容")
    private String content;
    @Schema(description = "是否已读：0-未读，1-已读")
    private Integer isRead;
    @Schema(description = "关联事件类型：1-到期提醒，2-逾期/归还类事件")
    private Integer eventType;
    @Schema(description = "关联借阅单号")
    private String refBorrowNo;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
