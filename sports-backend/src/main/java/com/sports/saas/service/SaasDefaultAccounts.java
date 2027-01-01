package com.sports.saas.service;

import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.LocalDateTime;

/**
 * SaaS 模式默认账号引导：
 * - super / super123：服务器管理员（SERVER 组织）
 * - root / root123：地区管理员（默认地区组织 ROOT_REGION，隶属 SERVER）
 * - admin / admin123：单位/原运动会功能账号；仅在不存在时创建并绑定默认单位 ROOT_UNIT，
 *   已有 admin 账号（历史超管）保持原样，保证升级与既有测试向后兼容。
 *
 * <p>仅 sports.saas.enabled=true 时执行；单机构部署不创建任何 SaaS 账号与组织。</p>
 */
@Slf4j
@Component
@Order(16)
@RequiredArgsConstructor
public class SaasDefaultAccounts implements CommandLineRunner {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        // 未安装前不得创建用户，否则 userRepository.count()>0 会让安装向导误判为已安装
        if (!properties.isEnabled()) return;
        if (!new File("./data/installed.flag").exists() && userRepository.count() == 0) return;
        ensureAccounts();
    }

    /** 安装向导完成后亦调用，确保 super/root 默认账号立即可用（幂等，不依赖启动顺序） */
    public void ensureAccounts() {
        if (!properties.isEnabled()) return;
        String serverCode = properties.getServerCode();
        SaasOrganization server = orgRepository.findByCode(serverCode).orElseGet(() ->
                orgRepository.save(SaasOrganization.builder()
                        .code(serverCode).name("服务器管理员")
                        .level(SaasOrganization.LEVEL_SERVER)
                        .status(SaasOrganization.STATUS_ACTIVE)
                        .remark("系统初始化根组织")
                        .build()));

        ensureUser("super", "super123", "服务器管理员", "ROLE_SUPER_ADMIN", server, null);

        SaasOrganization region = ensureOrg("ROOT_REGION", "默认地区组织", SaasOrganization.LEVEL_REGION,
                server.getId(), serverCode, null);
        ensureUser("root", "root123", "地区管理员", "ROLE_REGION_ADMIN", region, serverCode);

        SaasOrganization unit = ensureOrg("ROOT_UNIT", "默认单位", SaasOrganization.LEVEL_UNIT,
                region.getId(), region.getCode(), region.getCode());
        if (userRepository.findByUsername("admin").isEmpty()) {
            ensureUser("admin", "admin123", "系统管理员", "ROLE_UNIT_ADMIN", unit, region.getCode());
        }
    }

    private SaasOrganization ensureOrg(String code, String name, String level,
                                       Long parentId, String parentCode, String regionCode) {
        return orgRepository.findByCode(code).orElseGet(() -> {
            SaasOrganization saved = orgRepository.save(SaasOrganization.builder()
                    .code(code).name(name).level(level)
                    .parentId(parentId).parentCode(parentCode)
                    .regionCode(regionCode).unitCode(SaasOrganization.LEVEL_UNIT.equals(level) ? code : null)
                    .status(SaasOrganization.STATUS_ACTIVE)
                    .remark("SaaS 默认账号初始化")
                    .build());
            log.info("SaaS 初始化组织: {} ({})", code, level);
            return saved;
        });
    }

    private void ensureUser(String username, String rawPassword, String name, String role,
                            SaasOrganization org, String regionCode) {
        if (userRepository.findByUsername(username).isPresent()) return;
        LocalDateTime now = LocalDateTime.now();
        userRepository.save(User.builder()
                .username(username)
                .password(passwordEncoder.encode(rawPassword))
                .name(name)
                .role(role)
                .status("active")
                .orgId(org.getId())
                .orgCode(org.getCode())
                .regionCode(regionCode)
                .unitCode(SaasOrganization.LEVEL_UNIT.equals(org.getLevel()) ? org.getCode() : null)
                .createdAt(now)
                .updatedAt(now)
                .build());
        log.info("SaaS 初始化账号: {} ({})", username, role);
    }
}
