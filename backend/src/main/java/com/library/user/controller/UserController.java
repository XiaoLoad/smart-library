package com.library.user.controller;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.common.PageClamp;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.user.dto.UserAddRequest;
import com.library.user.dto.UserInfoVo;
import com.library.user.dto.UserProfileUpdateRequest;
import com.library.user.dto.UserUpdateRequest;
import com.library.user.dto.UserVo;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import com.library.security.CurrentUser;
import com.library.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户控制器
 */
@Tag(name = "用户管理", description = "个人信息、读者名录（管理员）、读者新增/编辑与禁用")
@RestController
@RequestMapping("/user")
public class UserController {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private UserService userService;

    @Operation(summary = "当前用户信息", description = "从 token 解析身份并回查用户表，返回用户基本信息")
    @GetMapping("/info")
    public Result<UserInfoVo> info() {
        CurrentUser cu = CurrentUser.get();
        User user = userMapper.selectById(cu.getUserId());
        if (user == null) {
            return Result.error(404, "用户不存在");
        }
        UserVo vo = UserVo.builder()
                .id(user.getId())
                .username(user.getUsername())
                .realName(user.getRealName())
                .userType(user.getUserType())
                .roleName(user.getRoleName())
                .avatar(user.getAvatar())
                .build();
        UserInfoVo data = new UserInfoVo();
        data.setUser(vo);
        return Result.success(data);
    }

    @Operation(summary = "读者名录（管理员）", description = "分页返回全部用户（密码脱敏），可按姓名/账号等关键词搜索")
    @GetMapping("/list")
    public Result<PageResult<User>> list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") int size,
            @Parameter(description = "关键词（姓名/账号/学号等）") @RequestParam(required = false) String keyword) {
        if (!isAdmin(CurrentUser.get())) {
            return Result.error(403, "仅管理员可查看读者名录");
        }
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<User> list = userMapper.selectList(keyword);
        // 脱敏：名录只需身份与联系方式，密码哈希不出后端
        list.forEach(u -> u.setPassword(null));
        PageInfo<User> info = new PageInfo<>(list);
        return Result.success(new PageResult<>(info.getList(), info.getTotal()));
    }

    @Operation(summary = "读者详情（管理员）", description = "密码脱敏返回")
    @GetMapping("/detail")
    public Result<User> detail(@Parameter(description = "用户 ID") @RequestParam Long id) {
        if (!isAdmin(CurrentUser.get())) {
            return Result.error(403, "仅管理员可查看读者详情");
        }
        User user = userMapper.selectById(id);
        if (user == null) {
            return Result.error(404, "用户不存在");
        }
        // 超级管理（演示后门）账号仅超管可见：名录已过滤，详情接口同样隔离，
        // 避免管理员按 ID 探测/查看后门账号
        if (user.getUserType() != null && user.getUserType() == UserType.SUPER_ADMIN
                && (CurrentUser.get().getUserType() == null
                || CurrentUser.get().getUserType() != UserType.SUPER_ADMIN)) {
            return Result.error(403, "仅超级管理可查看该账号");
        }
        // 脱敏：不返回密码
        user.setPassword(null);
        return Result.success(user);
    }

    // 本人档案（自助）

    /**
     * 查看本人完整档案。与管理员的 /user/detail 不同，此处恒取 token 里的本人 id，
     * 不接受任何入参，读者拿不到别人的记录。
     */
    @Operation(summary = "本人完整档案", description = "恒取 token 中的本人 id，不接受入参，密码脱敏返回")
    @GetMapping("/profile")
    public Result<User> profile() {
        User user = userMapper.selectById(CurrentUser.get().getUserId());
        if (user == null) {
            return Result.error(404, "用户不存在");
        }
        user.setPassword(null);
        return Result.success(user);
    }

    /**
     * 修改本人联系方式（写操作）。档案信息不在可改范围，由管理员在读者管理中维护。
     */
    @Operation(summary = "修改本人联系方式", description = "仅可改邮箱与手机；档案信息（姓名/学号/院系等）由管理员维护")
    @PostMapping("/profile/update")
    public Result<User> updateProfile(@Valid @RequestBody UserProfileUpdateRequest req) {
        User user = userService.updateProfile(CurrentUser.get().getUserId(), req);
        user.setPassword(null);
        return Result.success("保存成功", user);
    }

    @Operation(summary = "新增读者（管理员）", description = "用户名查重；status 不传默认 1 正常。禁用已有账号可将 status 置 0，禁用后该账号无法登录且旧 token 立即失效")
    @PostMapping("/add")
    public Result<User> add(@Valid @RequestBody UserAddRequest req) {
        if (!isAdmin(CurrentUser.get())) {
            return Result.error(403, "仅管理员可新增读者");
        }
        User user = userService.add(req);
        user.setPassword(null);
        return Result.success("新增成功", user);
    }

    @Operation(summary = "编辑读者（管理员）",
            description = "管理员身份不可被降级为教师/学生（防止系统失去唯一管理员）；"
                    + "工号/学号唯一，空白字符串会规范化为 NULL 以避免唯一键冲突。")
    @PostMapping("/update")
    public Result<User> update(@Valid @RequestBody UserUpdateRequest req) {
        if (!isAdmin(CurrentUser.get())) {
            return Result.error(403, "仅管理员可编辑读者");
        }
        User user = userService.update(req);
        user.setPassword(null);
        return Result.success("更新成功", user);
    }

    /** 读者名录相关操作一律限管理员；token 里缺 userType 按无权限处理 */
    private boolean isAdmin(CurrentUser cu) {
        return cu != null && UserType.isAdminLevel(cu.getUserType());
    }
}
