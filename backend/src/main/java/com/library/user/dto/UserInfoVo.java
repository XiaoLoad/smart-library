package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 当前登录用户信息。
 */
@Data
@Schema(description = "当前登录用户信息")
public class UserInfoVo {
    @Schema(description = "用户基本信息")
    private UserVo user;
}
