package com.library.notify.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Schema(description = "通知规则（按事件与渠道配置通知模板及触发时机）")
public class NotificationRule {
    @Schema(description = "规则 ID")
    private Long id;
    @Schema(description = "事件类型编码")
    private String eventType;
    @Schema(description = "发送渠道：MAIL-邮件，STATION-站内信")
    private String channel;
    @Schema(description = "是否启用：0-停用，1-启用")
    private Integer enabled;
    @Schema(description = "提前触发天数（相对应还日期）")
    private Integer offsetDays;
    @Schema(description = "通知标题模板（支持占位符）")
    private String subjectTpl;
    @Schema(description = "通知正文模板（支持占位符）")
    private String bodyTpl;
    @Schema(description = "最后更新时间")
    private LocalDateTime updatedAt;
}
