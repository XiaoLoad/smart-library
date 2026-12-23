package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "新增读者请求（管理员）")
public class UserAddRequest {
    @Schema(description = "登录账号（全局唯一）", example = "zhangsan")
    @NotBlank(message = "用户名不能为空")
    @Size(max = 50, message = "用户名长度不能超过 50 个字符")
    private String username;

    @Schema(description = "初始密码")
    @NotBlank(message = "密码不能为空")
    @Size(max = 100, message = "密码长度不能超过 100 个字符")
    private String password;

    @Schema(description = "真实姓名", example = "张三")
    @NotBlank(message = "姓名不能为空")
    @Size(max = 50, message = "姓名长度不能超过 50 个字符")
    private String realName;

    @Schema(description = "用户类型：1 教师 / 2 学生 / 3 管理员（超级管理仅启动配置种入，不接受接口创建）", example = "2")
    @NotNull(message = "类型不能为空")
    private Integer userType;

    @Schema(description = "邮箱（催还/通知用，可空）", example = "zhangsan@stu.edu.cn")
    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100 个字符")
    private String email;

    @Schema(description = "手机号（可空；一旦填写须为 11 位手机号）", example = "13800138000")
    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号须为 11 位手机号")
    @Size(max = 20, message = "手机号长度不能超过 20 个字符")
    private String phone;

    @Schema(description = "工号（教师身份，唯一）")
    @Size(max = 30, message = "工号长度不能超过 30 个字符")
    private String teacherNo;

    @Schema(description = "院系（教师身份）")
    @Size(max = 60, message = "院系长度不能超过 60 个字符")
    private String department;

    @Schema(description = "职称（教师身份）")
    @Size(max = 30, message = "职称长度不能超过 30 个字符")
    private String title;

    @Schema(description = "学号（学生身份，唯一）")
    @Size(max = 30, message = "学号长度不能超过 30 个字符")
    private String studentNo;

    @Schema(description = "班级（学生身份）")
    @Size(max = 30, message = "班级长度不能超过 30 个字符")
    private String className;

    @Schema(description = "年级（学生身份）")
    @Size(max = 10, message = "年级长度不能超过 10 个字符")
    private String grade;

    @Schema(description = "专业（学生身份）")
    @Size(max = 60, message = "专业长度不能超过 60 个字符")
    private String major;

    @Schema(description = "账号状态：1 正常 / 0 禁用（不传默认 1）", example = "1")
    private Integer status;
}
