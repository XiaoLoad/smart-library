package com.library.ops.service;

import com.library.common.EnabledStatus;
import com.library.common.UserType;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 演示后门账号（超级管理）的环境变量受控初始化器。
 * <p>
 * 设计目标：不再把固定密码硬编码进代码/迁移，发版环境不配置环境变量即关闭后门：
 * <ul>
 *   <li>配置了 {@code SUPER_ADMIN_PASSWORD}（可写在 backend/.env，由 spring.config.import 导入）：
 *       账号不存在则创建，已存在则启用并按配置校准密码（改密后自增 token 版本注销旧登录）；</li>
 *   <li>未配置：账号保持/置为禁用状态，无法登录。</li>
 * </ul>
 * 仅当目标用户名已是超级管理（或不存在）时才操作，避免配置错用户名时误改写正常账号。
 */
@Slf4j
@Component
public class SuperAdminInitializer implements CommandLineRunner {

    @Value("${SUPER_ADMIN_USERNAME:super_admin}")
    private String superAdminUsername;

    @Value("${SUPER_ADMIN_PASSWORD:}")
    private String superAdminPassword;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        User existing = userMapper.selectByUsername(superAdminUsername);
        boolean enabledByConfig = superAdminPassword != null && !superAdminPassword.isBlank();
        if (!enabledByConfig) {
            disableIfNeeded(existing);
            return;
        }
        if (existing == null) {
            createAccount();
            return;
        }
        if (existing.getUserType() == null || existing.getUserType() != UserType.SUPER_ADMIN) {
            // 配置的用户名指向了真实用户（如 admin），拒绝改写，避免后门配置误提权/覆盖正常账号
            log.warn("SuperAdminInitializer: 用户名 {} 已被非超级管理账号占用，跳过后门账号初始化", superAdminUsername);
            return;
        }
        syncAccount(existing);
    }

    /** 未配置密码：禁用后门账号（旧 token 因 JwtInterceptor 回查 status 立即失效） */
    private void disableIfNeeded(User existing) {
        if (existing == null || existing.getUserType() == null || existing.getUserType() != UserType.SUPER_ADMIN) {
            return;
        }
        if (existing.getStatus() != null && existing.getStatus() == EnabledStatus.ENABLED) {
            existing.setStatus(EnabledStatus.DISABLED);
            userMapper.update(existing);
            log.info("SuperAdminInitializer: 未配置 SUPER_ADMIN_PASSWORD，超级管理账号 {} 已禁用", superAdminUsername);
        }
    }

    /** 配置了密码且账号不存在：创建超级管理账号（不固定主键，由自增分配） */
    private void createAccount() {
        User user = new User();
        user.setUsername(superAdminUsername);
        user.setPassword(passwordEncoder.encode(superAdminPassword));
        user.setRealName("演示超级管理");
        user.setUserType(UserType.SUPER_ADMIN);
        user.setRoleName("超级管理");
        user.setStatus(EnabledStatus.ENABLED);
        user.setAvatar("");
        userMapper.insert(user);
        log.info("SuperAdminInitializer: 已按 SUPER_ADMIN_PASSWORD 创建超级管理账号 {}", superAdminUsername);
    }

    /** 配置了密码且账号已存在：启用并校准密码 */
    private void syncAccount(User existing) {
        boolean changed = false;
        String stored = existing.getPassword();
        boolean storedIsBcrypt = stored != null
                && (stored.startsWith("$2a") || stored.startsWith("$2b") || stored.startsWith("$2y"));
        if (!storedIsBcrypt || !passwordEncoder.matches(superAdminPassword, stored)) {
            userMapper.updatePassword(existing.getId(), passwordEncoder.encode(superAdminPassword));
            // 改密后旧 JWT 立即失效（JwtInterceptor 比对 token_version）
            userMapper.incrementTokenVersion(existing.getId());
            changed = true;
        }
        if (existing.getStatus() == null || existing.getStatus() != EnabledStatus.ENABLED) {
            existing.setStatus(EnabledStatus.ENABLED);
            changed = true;
        }
        if (existing.getUserType() == null || existing.getUserType() != UserType.SUPER_ADMIN) {
            existing.setUserType(UserType.SUPER_ADMIN);
            existing.setRoleName("超级管理");
            changed = true;
        }
        if (changed) {
            userMapper.update(existing);
            log.info("SuperAdminInitializer: 已启用超级管理账号 {}", superAdminUsername);
        }
    }
}
