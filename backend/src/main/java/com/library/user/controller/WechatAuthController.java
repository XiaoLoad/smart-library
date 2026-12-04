package com.library.user.controller;

import com.library.common.Result;
import com.library.user.dto.LoginResponse;
import com.library.user.dto.WechatCodeRequest;
import com.library.user.dto.WechatStatusVo;
import com.library.security.CurrentUser;
import com.library.user.service.WechatAuthService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 微信小程序登录 / 绑定（读者端）。
 * /auth/wechat-login 免登录；其余接口需携带 JWT。
 */
@Tag(name = "微信登录", description = "小程序端微信登录与账号绑定")
@RestController
@RequestMapping("/auth")
public class WechatAuthController {

    @Autowired
    private WechatAuthService wechatAuthService;

    @Operation(summary = "微信一键登录", description = "凭 wx.login 的 code 换取登录态；仅已绑定微信的账号可用。后端需配置 WECHAT_APPID/SECRET")
    @SecurityRequirements     // 免登录接口，覆盖全局 Bearer 要求
    @PostMapping("/wechat-login")
    public Result<LoginResponse> wechatLogin(@Valid @RequestBody WechatCodeRequest req) {
        return Result.success("登录成功", wechatAuthService.login(req.getCode()));
    }

    @Operation(summary = "绑定微信", description = "绑定当前登录用户与当前微信（一个微信只能绑定一个账号）")
    @PostMapping("/wechat-bind")
    public Result<Void> bind(@Valid @RequestBody WechatCodeRequest req) {
        wechatAuthService.bind(CurrentUser.get().getUserId(), req.getCode());
        return Result.success("绑定成功", null);
    }

    @Operation(summary = "解绑微信")
    @PostMapping("/wechat-unbind")
    public Result<Void> unbind() {
        wechatAuthService.unbind(CurrentUser.get().getUserId());
        return Result.success("已解绑", null);
    }

    @Operation(summary = "微信绑定状态")
    @GetMapping("/wechat-status")
    public Result<WechatStatusVo> status() {
        boolean bound = wechatAuthService.isBound(CurrentUser.get().getUserId());
        WechatStatusVo data = new WechatStatusVo();
        data.setBound(bound);
        return Result.success(data);
    }
}
