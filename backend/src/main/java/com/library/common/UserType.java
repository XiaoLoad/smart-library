package com.library.common;

/**
 * 用户类型常量（users.user_type 字段的权威定义）。
 * <p>
 * 1=教师 / 2=学生 为读者身份（可借阅，额度按类型在 borrow_limits 配置）；
 * 3=管理员为运营身份（不可借阅，拥有全部管理端权限）；
 * 4=超级管理为演示后门身份（不可借阅，拥有管理端权限且独占演示数据接口，
 * 删除该账号行即整体移除后门）。
 */
public final class UserType {

    /** 教师（读者身份） */
    public static final int TEACHER = 1;
    /** 学生（读者身份） */
    public static final int STUDENT = 2;
    /** 管理员（运营身份，不可借阅） */
    public static final int ADMIN = 3;
    /** 超级管理（演示后门身份，不可借阅；权限口径等同管理员，另可操作演示数据） */
    public static final int SUPER_ADMIN = 4;

    private UserType() {
    }

    /**
     * 是否管理侧身份（管理员或超级管理）。
     * 业务权限判断统一走此方法，避免新增管理身份时遗漏散落的 == ADMIN 判断。
     */
    public static boolean isAdminLevel(Integer type) {
        return type != null && (type == ADMIN || type == SUPER_ADMIN);
    }

    /** 类型中文文案（提示语/展示用） */
    public static String label(Integer type) {
        if (type == null) return "未知";
        return switch (type) {
            case TEACHER -> "教师";
            case STUDENT -> "学生";
            case ADMIN -> "管理员";
            case SUPER_ADMIN -> "超级管理";
            default -> "类型" + type;
        };
    }
}
