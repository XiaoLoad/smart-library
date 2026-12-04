package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 读者自助修改个人信息的请求。
 * <p>
 * 只声明本人可维护的字段——联系方式。姓名、身份、学号/工号、状态，以及院系/职称/班级/
 * 年级/专业等档案信息均由图书馆维护，不在此声明：请求体里多带的这些字段在反序列化阶段就被丢弃，
 * 本人无从改动。
 */
@Data
@Schema(description = "读者自助修改联系方式（仅邮箱与手机号；档案信息由管理员维护）")
public class UserProfileUpdateRequest {

    @Schema(description = "邮箱（必填）", example = "zhangsan@stu.edu.cn")
    @NotBlank(message = "邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    @Size(max = 80, message = "邮箱长度不能超过 80 个字符")
    private String email;

    @Schema(description = "手机号（必填，11 位）", example = "13800138000")
    @NotBlank(message = "手机号不能为空")
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号须为 11 位")
    private String phone;
}
