package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 微信绑定状态。
 */
@Data
@Schema(description = "微信绑定状态")
public class WechatStatusVo {
    @Schema(description = "当前用户是否已绑定微信")
    private Boolean bound;
}
