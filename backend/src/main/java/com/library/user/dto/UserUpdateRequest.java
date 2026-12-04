package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "编辑读者请求（管理员，部分更新：字段传 null 则保持原值）")
public class UserUpdateRequest {
    @Schema(description = "读者用户 ID")
    @NotNull(message = "ID不能为空")
    private Long id;

    @Schema(description = "真实姓名（可空=不修改）")
    @Size(max = 50, message = "姓名长度不能超过 50 个字符")
    private String realName;

    @Schema(description = "用户类型：1 教师 / 2 学生（管理员身份不可被修改/降级）", example = "2")
    private Integer userType;

    @Schema(description = "邮箱（可空=不修改）")
    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100 个字符")
    private String email;

    @Schema(description = "手机号（可空=不修改；一旦填写须为 11 位手机号）")
    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号须为 11 位手机号")
    @Size(max = 20, message = "手机号长度不能超过 20 个字符")
    private String phone;

    @Schema(description = "工号（教师身份，唯一；空白字符串会被规范化为 NULL）")
    @Size(max = 30, message = "工号长度不能超过 30 个字符")
    private String teacherNo;

    @Schema(description = "院系（教师身份）")
    @Size(max = 60, message = "院系长度不能超过 60 个字符")
    private String department;

    @Schema(description = "职称（教师身份）")
    @Size(max = 30, message = "职称长度不能超过 30 个字符")
    private String title;

    @Schema(description = "学号（学生身份，唯一；空白字符串会被规范化为 NULL）")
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

    @Schema(description = "账号状态：1 正常 / 0 禁用（禁用后无法登录且旧 token 立即失效）", example = "1")
    private Integer status;
}
