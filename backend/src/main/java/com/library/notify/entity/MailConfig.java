package com.library.notify.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "邮件服务器 SMTP 配置")
public class MailConfig {
    @Schema(description = "配置 ID")
    private Long id;
    @Schema(description = "SMTP 服务器地址")
    private String smtpHost;
    @Schema(description = "SMTP 端口")
    private Integer smtpPort;
    @Schema(description = "发件认证账号")
    private String username;
    @Schema(description = "认证密码/授权码（查询接口不回显；保存留空表示保持不变）")
    private String password;
    @Schema(description = "发件人邮箱地址")
    private String fromAddr;
    @Schema(description = "是否启用 TLS：0-关闭，1-开启")
    private Integer useTls;
    @Schema(description = "是否启用该配置：0-停用，1-启用")
    private Integer enabled;
}
