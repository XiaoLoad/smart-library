package com.library.user.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 用户实体（对应 users 表）。
 * <p>
 * {@link #userType} 取值见 {@link com.library.common.UserType}（1 教师 / 2 学生 / 3 管理员）；
 * {@link #status} 取值：1 正常 / 0 禁用。教师字段（工号/院系/职称）与学生字段
 * （学号/班级/年级/专业）按身份二选一填写。
 */
@Data
@Schema(description = "用户信息（所有接口返回的 password 均已脱敏置空）")
public class User {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "登录账号", example = "zhangsan")
    private String username;
    @Schema(description = "密码（接口恒返回 null，不出后端）")
    private String password;
    /**
     * 内部字段：token 版本。改密时自增，旧 JWT 立即失效；不返回前端。
     */
    @JsonIgnore
    private Long tokenVersion;
    @Schema(description = "真实姓名")
    private String realName;
    @Schema(description = "用户类型：1 教师 / 2 学生 / 3 管理员", example = "2")
    private Integer userType;
    @Schema(description = "角色名称（userType 的中文冗余，展示用）")
    private String roleName;
    @Schema(description = "邮箱（催还/通知用）")
    private String email;
    @Schema(description = "手机号")
    private String phone;
    @Schema(description = "账号状态：1 正常 / 0 禁用", example = "1")
    private Integer status;
    @Schema(description = "注册时间")
    private LocalDateTime createTime;
    @Schema(description = "头像 URL（空串表示未设置）")
    private String avatar;
    @Schema(description = "工号（教师身份）")
    private String teacherNo;
    @Schema(description = "院系（教师身份）")
    private String department;
    @Schema(description = "职称（教师身份）")
    private String title;
    @Schema(description = "学号（学生身份）")
    private String studentNo;
    @Schema(description = "班级（学生身份）")
    private String className;
    @Schema(description = "年级（学生身份）")
    private String grade;
    @Schema(description = "专业（学生身份）")
    private String major;
}
