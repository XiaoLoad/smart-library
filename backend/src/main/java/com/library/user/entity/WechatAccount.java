package com.library.user.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 微信小程序账号绑定（一个微信绑定一个系统用户）
 */
@Data
@Schema(description = "微信小程序账号绑定（一个微信绑定一个系统用户）")
public class WechatAccount {
    @Schema(description = "绑定记录 ID")
    private Long id;
    @Schema(description = "绑定的系统用户 ID")
    private Long userId;
    @Schema(description = "微信 openid")
    private String openid;
    @Schema(description = "微信 unionid（可能为空）")
    private String unionid;
    @Schema(description = "绑定时间")
    private LocalDateTime createTime;
}
