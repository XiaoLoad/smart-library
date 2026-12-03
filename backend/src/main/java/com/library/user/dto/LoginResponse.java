package com.library.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import com.library.user.dto.UserVo;

/**
 * 登录响应
 */
@Data
@AllArgsConstructor
public class LoginResponse {
    private String token;
    private UserVo user;
}
