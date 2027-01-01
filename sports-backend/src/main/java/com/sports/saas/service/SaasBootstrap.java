package com.sports.saas.service;

import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * SaaS 模式启动引导：仅当 sports.saas.enabled=true 时确保服务器根组织存在。
 *
 * <p>单机构模式完全不落一条 SaaS 数据，不改动任何既有用户。</p>
 */
@Slf4j
@Component
@Order(15)
@RequiredArgsConstructor
public class SaasBootstrap implements CommandLineRunner {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;

    @Override
    public void run(String... args) {
        if (!properties.isEnabled()) {
            return;
        }
        String code = properties.getServerCode();
        if (!orgRepository.existsByCode(code)) {
            orgRepository.save(SaasOrganization.builder()
                    .code(code)
                    .name("服务器管理员")
                    .level(SaasOrganization.LEVEL_SERVER)
                    .parentId(null)
                    .status(SaasOrganization.STATUS_ACTIVE)
                    .remark("系统初始化根组织")
                    .build());
            log.info("SaaS 模式已初始化根组织: {}", code);
        }
    }
}
