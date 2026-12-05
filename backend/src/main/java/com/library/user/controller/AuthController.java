package com.library.user.controller;

import com.library.common.EnabledStatus;
import com.library.common.Result;
import com.library.common.exception.BusinessException;
import com.library.user.dto.LoginRequest;
import com.library.user.dto.LoginResponse;
import com.library.user.dto.UserVo;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import com.library.security.JwtUtil;
import com.library.security.LoginAttemptGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证控制器
 */
@Tag(name = "认证", description = "登录与 token 签发；本分组接口免登录")
@RestController
public class AuthController {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private LoginAttemptGuard loginAttemptGuard;

    /**
     * 登录失败时拒绝计数不区分「用户不存在」与「密码错误」：
     * 同一提示语避免给攻击者提供用户名存在性的探测信号。
     */
    private static final String BAD_CREDENTIALS = "用户名或密码错误";

    @Operation(summary = "账号密码登录",
            description = "成功返回 JWT token（24 小时有效）与用户信息。"
                    + "账号被禁用与用户名/密码错误统一返回「用户名或密码错误」，不做区分；"
                    + "连续失败会触发按账号+IP 的锁定保护（LoginAttemptGuard）。")
    @SecurityRequirements     // 覆盖全局 Bearer 要求：登录本身免认证
    @PostMapping("/auth/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        String ip = loginAttemptGuard.clientIp();
        loginAttemptGuard.check(req.getUsername(), ip);
        User user = userMapper.selectByUsername(req.getUsername());
        if (user == null || user.getStatus() != EnabledStatus.ENABLED) {
            loginAttemptGuard.onFailure(req.getUsername(), ip);
            throw new BusinessException(401, BAD_CREDENTIALS);
        }
        if (!passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            loginAttemptGuard.onFailure(req.getUsername(), ip);
            throw new BusinessException(401, BAD_CREDENTIALS);
        }
        loginAttemptGuard.onSuccess(req.getUsername(), ip);
        long tokenVersion = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        String token = jwtUtil.generate(user.getId(), user.getUsername(), user.getUserType(), tokenVersion);
        UserVo vo = UserVo.builder()
                .id(user.getId())
                .username(user.getUsername())
                .realName(user.getRealName())
                .userType(user.getUserType())
                .roleName(user.getRoleName())
                .avatar(user.getAvatar())
                .build();
        return Result.success("登录成功", new LoginResponse(token, vo));
    }
}
