package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 微信登录/绑定请求（wx.login 返回的 code）
 */
@Data
@Schema(description = "微信登录/绑定请求")
public class WechatCodeRequest {
    @Schema(description = "wx.login 获取的临时凭证 code（一次性，5 分钟有效）")
    @NotBlank(message = "code 不能为空")
    private String code;
}
