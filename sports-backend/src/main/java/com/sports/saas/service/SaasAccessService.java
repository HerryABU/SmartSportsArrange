package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.dto.request.LoginRequest;
import com.sports.entity.user.User;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SaaS 登录准入校验：管理员入口 / 单位入口双通道。
 *
 * <p>.enabled=false 时直接返回，保持单机构原版登录行为完全不变。</p>
 */
@Service
@RequiredArgsConstructor
public class SaasAccessService {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", properties.isEnabled());
        out.put("serverCode", properties.getServerCode());
        out.put("exportTtlDays", properties.getExportTtlDays());
        out.put("onboardingDbTypes", properties.getOnboardingDbTypes());
        return out;
    }

    @Transactional(readOnly = true)
    public void verifyLogin(LoginRequest request, User user) {
        if (!properties.isEnabled()) return;

        String entry = normalizeEntry(request.getEntry());
        if (LoginRequest.ENTRY_UNIT.equals(entry) || LoginRequest.ENTRY_MEMBER.equals(entry)) {
            verifyUnitEntry(request, user);
        } else {
            verifyAdminEntry(entry, request, user);
        }
    }

    private String normalizeEntry(String raw) {
        if (raw == null || raw.isBlank()) return LoginRequest.ENTRY_ADMIN;
        String entry = raw.trim().toUpperCase();
        if (LoginRequest.ENTRY_SERVER.equals(entry) || LoginRequest.ENTRY_REGION.equals(entry)
                || LoginRequest.ENTRY_UNIT_ADMIN.equals(entry) || LoginRequest.ENTRY_ADMIN.equals(entry)
                || LoginRequest.ENTRY_UNIT.equals(entry) || LoginRequest.ENTRY_MEMBER.equals(entry)) {
            return entry;
        }
        throw BusinessException.badRequest("未知的登录入口: " + entry);
    }

    /** 管理员入口：服务器 / 地区 / 单位管理员；有上级单位必须填写上级 ID。 */
    private void verifyAdminEntry(String entry, LoginRequest request, User user) {
        String role = user.getRole();
        if (!"ROLE_SUPER_ADMIN".equals(role) && !"ROLE_REGION_ADMIN".equals(role)
                && !"ROLE_UNIT_ADMIN".equals(role)) {
            throw BusinessException.forbidden("该账号不是管理员，请从「单位成员登录」入口进入");
        }
        if (LoginRequest.ENTRY_SERVER.equals(entry) && !"ROLE_SUPER_ADMIN".equals(role)) {
            throw BusinessException.forbidden("该账号不是服务器管理员，请选择对应登录入口");
        }
        if (LoginRequest.ENTRY_REGION.equals(entry) && !"ROLE_REGION_ADMIN".equals(role)) {
            throw BusinessException.forbidden("该账号不是地区管理员，请选择对应登录入口");
        }
        if (LoginRequest.ENTRY_UNIT_ADMIN.equals(entry) && !"ROLE_UNIT_ADMIN".equals(role)) {
            throw BusinessException.forbidden("该账号不是单位管理员，请选择对应登录入口");
        }
        SaasOrganization org = orgOf(user);
        if (org == null) {
            if ("ROLE_SUPER_ADMIN".equals(role)) return; // 兼容历史超管账号
            throw BusinessException.forbidden("账号未绑定组织，请联系服务器管理员");
        }
        requireActive(org);
        if (LoginRequest.ENTRY_SERVER.equals(entry)
                && !SaasOrganization.LEVEL_SERVER.equals(org.getLevel())) {
            throw BusinessException.forbidden("该账号不属于服务器管理员组织");
        }
        if (LoginRequest.ENTRY_REGION.equals(entry)
                && !SaasOrganization.LEVEL_REGION.equals(org.getLevel())) {
            throw BusinessException.forbidden("该账号不属于地区管理员组织");
        }
        if (LoginRequest.ENTRY_UNIT_ADMIN.equals(entry)
                && !SaasOrganization.LEVEL_UNIT.equals(org.getLevel())) {
            throw BusinessException.forbidden("该账号不属于单位管理员组织");
        }
        if (org.getParentId() != null && request.getParentId() == null) {
            throw BusinessException.badRequest("该组织存在上级组织，登录时必须填写上级 ID");
        }
        if (org.getParentId() != null && !org.getParentId().equals(request.getParentId())) {
            throw BusinessException.badRequest("上级 ID 与所属组织不匹配");
        }
    }

    /**
     * 单位登录入口（面向单位下老师与个人）：
     * 先输入区组织代码（可空选），再输入自己单位代码，最后输入账号密码。
     * 单位有上级地区时，区组织代码必填且必须匹配；无上级时区组织代码可留空。
     */
    private void verifyUnitEntry(LoginRequest request, User user) {
        String unitCode = trim(request.getUnitCode());
        if (unitCode.isEmpty()) {
            throw BusinessException.badRequest("请先填写单位代码");
        }
        SaasOrganization unit = orgRepository.findByCode(unitCode)
                .orElseThrow(() -> BusinessException.badRequest("单位代码不存在"));
        if (!SaasOrganization.LEVEL_UNIT.equals(unit.getLevel())) {
            throw BusinessException.badRequest("该代码不是单位组织代码");
        }
        requireActive(unit);

        String regionCode = trim(request.getRegionCode());
        if (unit.getParentId() != null) {
            SaasOrganization parent = orgRepository.findById(unit.getParentId())
                    .orElseThrow(() -> BusinessException.badRequest("单位上级地区不存在"));
            if (regionCode.isEmpty()) {
                throw BusinessException.badRequest("该单位隶属地区组织，请先填写区组织代码");
            }
            if (!parent.getCode().equals(regionCode)) {
                throw BusinessException.badRequest("区组织代码与单位所属上级不匹配");
            }
        }
        if (user.getOrgId() != null && !user.getOrgId().equals(unit.getId())) {
            throw BusinessException.forbidden("该账号不属于单位 " + unitCode);
        }
        if (user.getOrgCode() != null && !user.getOrgCode().equals(unitCode)) {
            throw BusinessException.forbidden("该账号不属于单位 " + unitCode);
        }
    }

    private SaasOrganization orgOf(User user) {
        if (user.getOrgId() != null) return orgRepository.findById(user.getOrgId()).orElse(null);
        if (user.getOrgCode() != null && !user.getOrgCode().isBlank()) {
            return orgRepository.findByCode(user.getOrgCode()).orElse(null);
        }
        return null;
    }

    private void requireActive(SaasOrganization org) {
        if (SaasOrganization.STATUS_PENDING.equals(org.getStatus())) {
            throw BusinessException.forbidden("组织「" + org.getCode() + "」尚在审核中，请等待服务器管理员审核");
        }
        if (!SaasOrganization.STATUS_ACTIVE.equals(org.getStatus())) {
            throw BusinessException.forbidden("组织「" + org.getCode() + "」未通过审核，请联系服务器管理员");
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
