package com.library.common;

/**
 * 用户类型常量（users.user_type 字段的权威定义）。
 * <p>
 * 1=教师 / 2=学生 为读者身份（可借阅，额度按类型在 borrow_limits 配置）；
 * 3=管理员为运营身份（不可借阅，拥有全部管理端权限）。
 */
public final class UserType {

    /** 教师（读者身份） */
    public static final int TEACHER = 1;
    /** 学生（读者身份） */
    public static final int STUDENT = 2;
    /** 管理员（运营身份，不可借阅） */
    public static final int ADMIN = 3;

    private UserType() {
    }

    /** 类型中文文案（提示语/展示用） */
    public static String label(Integer type) {
        if (type == null) return "未知";
        return switch (type) {
            case TEACHER -> "教师";
            case STUDENT -> "学生";
            case ADMIN -> "管理员";
            default -> "类型" + type;
        };
    }
}
