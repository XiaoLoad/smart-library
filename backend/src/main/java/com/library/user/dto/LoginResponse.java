package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import com.library.user.dto.UserVo;

/**
 * 登录响应
 */
@Data
@AllArgsConstructor
@Schema(description = "登录响应（账号密码登录与微信登录共用）")
public class LoginResponse {
    @Schema(description = "JWT token（24 小时有效；后续请求放入 Authorization: Bearer {token}）")
    private String token;
    @Schema(description = "用户信息")
    private UserVo user;
}
