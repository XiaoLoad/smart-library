package com.library.user.entity;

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
public class User {
    /** 主键 */
    private Long id;
    /** 登录账号（唯一） */
    private String username;
    /** 密码（BCrypt 摘要，任何接口不回传） */
    private String password;
    /** 真实姓名 */
    private String realName;
    /** 用户类型：1 教师 / 2 学生 / 3 管理员 */
    private Integer userType;
    /** 角色名称（userType 的中文冗余，展示用） */
    private String roleName;
    /** 邮箱（催还/通知用） */
    private String email;
    /** 手机号 */
    private String phone;
    /** 账号状态：1 正常 / 0 禁用 */
    private Integer status;
    /** 注册时间 */
    private LocalDateTime createTime;
    /** 头像 URL（空串表示未设置） */
    private String avatar;
    /** 工号（教师身份；唯一索引，空串入库前会被规范化为 NULL） */
    private String teacherNo;
    /** 院系（教师身份） */
    private String department;
    /** 职称（教师身份） */
    private String title;
    /** 学号（学生身份；唯一索引，空串入库前会被规范化为 NULL） */
    private String studentNo;
    /** 班级（学生身份） */
    private String className;
    /** 年级（学生身份） */
    private String grade;
    /** 专业（学生身份） */
    private String major;
}
