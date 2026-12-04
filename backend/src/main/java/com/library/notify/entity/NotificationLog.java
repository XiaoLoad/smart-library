package com.library.notify.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Schema(description = "通知发送日志（邮件等渠道的发送记录）")
public class NotificationLog {
    @Schema(description = "日志 ID")
    private Long id;
    @Schema(description = "关联借阅单号")
    private String borrowNo;
    @Schema(description = "目标用户 ID")
    private Long userId;
    @Schema(description = "事件类型编码")
    private String eventType;
    @Schema(description = "发送渠道：MAIL-邮件，STATION-站内信")
    private String channel;
    @Schema(description = "发送状态：PENDING-待发送，SENT-已发送，SKIPPED-已跳过，FAILED-发送失败")
    private String status;
    @Schema(description = "收件邮箱")
    private String toEmail;
    @Schema(description = "邮件主题")
    private String subject;
    @Schema(description = "邮件内容")
    private String content;
    @Schema(description = "失败原因（发送失败时记录）")
    private String errorMsg;
    @Schema(description = "实际发送时间")
    private LocalDateTime sentAt;
    @Schema(description = "日志创建时间")
    private LocalDateTime createdAt;
    @Schema(description = "命中的通知规则 ID")
    private Long ruleId;
}
