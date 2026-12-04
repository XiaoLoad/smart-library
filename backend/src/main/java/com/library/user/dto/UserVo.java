package com.library.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

/**
 * 前端使用的用户视图对象
 */
@Data
@Builder
@AllArgsConstructor
@Schema(description = "用户视图对象（登录/用户信息接口返回，不含密码等敏感字段）")
public class UserVo {
    @Schema(description = "用户 ID")
    private Long id;
    @Schema(description = "登录账号")
    private String username;
    @Schema(description = "真实姓名")
    private String realName;
    @Schema(description = "用户类型：1 教师 / 2 学生 / 3 管理员", example = "2")
    private Integer userType;
    @Schema(description = "角色名称（userType 的中文冗余）")
    private String roleName;
    @Schema(description = "头像 URL（空串表示未设置）")
    private String avatar;
}
