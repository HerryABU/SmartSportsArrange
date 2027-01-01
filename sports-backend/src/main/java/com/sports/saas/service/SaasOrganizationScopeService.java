package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * SaaS 组织可见范围与权限判定：超管看全部，区域管理员看本地区及全部下级，单位看自己。
 */
@Service
@RequiredArgsConstructor
public class SaasOrganizationScopeService {

    private final SaasOrganizationRepository orgRepository;
    private final UserRepository userRepository;

    public boolean isSuperAdmin() {
        return hasAuthority("ROLE_SUPER_ADMIN");
    }

    public boolean isRegionAdmin() {
        return hasAuthority("ROLE_REGION_ADMIN");
    }

    public SaasOrganization currentOrg() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof com.sports.security.jwt.JwtUserDetails u)) return null;
        User user = userRepository.findByUsername(u.getUsername()).orElse(null);
        if (user == null) return null;
        if (user.getOrgId() != null) return orgRepository.findById(user.getOrgId()).orElse(null);
        if (user.getOrgCode() != null && !user.getOrgCode().isBlank()) {
            return orgRepository.findByCode(user.getOrgCode()).orElse(null);
        }
        return null;
    }

    /** 可见组织：超管全部，地区管理员本地区 + 递归下级，单位管理员仅自己 */
    public List<SaasOrganization> visibleOrganizations() {
        if (isSuperAdmin()) return orgRepository.findAll();
        SaasOrganization self = currentOrg();
        if (self == null) return List.of();
        List<SaasOrganization> all = orgRepository.findAll();
        if (SaasOrganization.LEVEL_REGION.equals(self.getLevel())) {
            Set<Long> allowed = new LinkedHashSet<>();
            allowed.add(self.getId());
            collectDescendants(all, self.getId(), allowed);
            return all.stream().filter(o -> allowed.contains(o.getId())).toList();
        }
        return List.of(self);
    }

    /** 区域管理员可审核本地区下属单位组织，超管可审核全部 */
    public void assertCanReview(SaasOrganization target) {
        if (isSuperAdmin()) return;
        SaasOrganization self = currentOrg();
        if (self == null || !SaasOrganization.LEVEL_REGION.equals(self.getLevel())
                || !SaasOrganization.LEVEL_UNIT.equals(target.getLevel())
                || !self.getId().equals(target.getParentId())) {
            throw BusinessException.forbidden("仅服务器管理员或所属区域管理员可审核该组织");
        }
    }

    /** 联赛设置权限：超管或该地区管理员本人 */
    public void assertCanManageRegion(SaasOrganization region) {
        if (isSuperAdmin()) return;
        SaasOrganization self = currentOrg();
        if (self == null || !SaasOrganization.LEVEL_REGION.equals(self.getLevel())
                || !self.getId().equals(region.getId())) {
            throw BusinessException.forbidden("仅服务器管理员或本地区管理员可设置联赛");
        }
    }

    private void collectDescendants(List<SaasOrganization> all, Long parentId, Set<Long> out) {
        List<SaasOrganization> children = all.stream()
                .filter(o -> parentId.equals(o.getParentId())).toList();
        for (SaasOrganization child : children) {
            if (out.add(child.getId())) collectDescendants(all, child.getId(), out);
        }
    }

    private boolean hasAuthority(String authority) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(x -> authority.equals(x.getAuthority()));
    }
}
