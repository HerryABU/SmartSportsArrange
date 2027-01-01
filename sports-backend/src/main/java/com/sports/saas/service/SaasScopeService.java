package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import com.sports.security.jwt.JwtUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * SaaS 托管 / 脱托管的组织范围单一来源。
 *
 * <p>任何数据库导出、下载、入驻上传、日志清单与异步任务查询都必须落在本服务解析出的
 * Scope 内：地区管理员只能操作本地区（含下属单位），服务器管理员仅负责审核与生成，
 * 不持有任何地区数据范围。</p>
 */
@Service
@RequiredArgsConstructor
public class SaasScopeService {

    private final UserRepository userRepository;
    private final SaasOrganizationRepository orgRepository;
    private final JdbcTemplate jdbc;

    public record Scope(
            boolean serverAdmin,
            Long organizationId,
            String organizationCode,
            String regionCode,
            Set<String> orgCodes,
            Set<Long> orgIds,
            Set<Long> meetIds,
            Set<String> usernames
    ) {
        public boolean owns(String code) {
            return code != null && orgCodes.contains(code);
        }

        public Scope forOrganization(String code) {
            return new Scope(false, organizationId, code, regionCode, orgCodes, orgIds, meetIds, usernames);
        }
    }

    /** 解析当前登录用户的数据范围；超管返回 serverAdmin=true 且空业务范围。 */
    public Scope resolve(Authentication auth) {
        String username = usernameOf(auth);
        if (username == null) throw BusinessException.forbidden("未识别当前登录用户");
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> BusinessException.forbidden("用户不存在: " + username));
        if (isSuperAdmin(auth)) {
            return new Scope(true, null, null, null, Set.of(), Set.of(), Set.of(), Set.of());
        }
        SaasOrganization org = resolveOrg(user);
        if (org == null) throw BusinessException.forbidden("当前用户未绑定组织");
        return scopeOf(org);
    }

    /** 按申请导出的组织代码构造其专属范围，供超管审核后生成该组织的脱托管包。 */
    public Scope scopeOfOrganization(String organizationCode) {
        if (organizationCode == null || organizationCode.isBlank()) {
            throw BusinessException.badRequest("缺少组织代码");
        }
        SaasOrganization org = orgRepository.findByCode(organizationCode.trim())
                .orElseThrow(() -> BusinessException.notFound("组织不存在: " + organizationCode));
        return scopeOf(org);
    }

    private Scope scopeOf(SaasOrganization org) {
        String regionCode = org.getRegionCode() != null && !org.getRegionCode().isBlank()
                ? org.getRegionCode()
                : (SaasOrganization.LEVEL_REGION.equals(org.getLevel()) ? org.getCode() : org.getParentCode());
        String ownCode = org.getCode();

        Set<String> codes = new LinkedHashSet<>();
        Set<Long> ids = new LinkedHashSet<>();
        codes.add(ownCode);
        ids.add(org.getId());
        // 地区代码相同的全部组织（本地区 + 下属单位）
        if (regionCode != null && !regionCode.isBlank()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT id, code FROM saas_organization WHERE region_code = ?", regionCode)) {
                codes.add(String.valueOf(col(row, "code")));
                ids.add(num(col(row, "id")));
            }
        }
        // 直接下属（parent_code 链）
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id, code FROM saas_organization WHERE parent_code = ?", ownCode)) {
            codes.add(String.valueOf(row.get("CODE")));
            ids.add(num(row.get("ID")));
        }

        Set<Long> meetIds = new LinkedHashSet<>();
        if (regionCode != null && !regionCode.isBlank()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT id FROM sports_meet WHERE region_code = ?", regionCode)) {
                meetIds.add(num(col(row, "id")));
            }
        }
        if (!codes.isEmpty()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT id FROM sports_meet WHERE unit_code IN (" + placeholders(codes.size()) + ")",
                    codes.toArray())) {
                meetIds.add(num(col(row, "id")));
            }
        }

        Set<String> usernames = new LinkedHashSet<>();
        if (!codes.isEmpty()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT username FROM sys_user WHERE org_code IN (" + placeholders(codes.size()) + ")",
                    codes.toArray())) {
                usernames.add(String.valueOf(col(row, "username")));
            }
        }
        if (regionCode != null && !regionCode.isBlank()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT username FROM sys_user WHERE region_code = ?", regionCode)) {
                usernames.add(String.valueOf(col(row, "username")));
            }
        }
        return new Scope(false, org.getId(), ownCode, regionCode,
                Set.copyOf(codes), Set.copyOf(ids), Set.copyOf(meetIds), Set.copyOf(usernames));
    }

    private SaasOrganization resolveOrg(User user) {
        if (user.getOrgCode() != null && !user.getOrgCode().isBlank()) {
            Optional<SaasOrganization> found = orgRepository.findByCode(user.getOrgCode().trim());
            if (found.isPresent()) return found.get();
        }
        if (user.getOrgId() != null) return orgRepository.findById(user.getOrgId()).orElse(null);
        return null;
    }

    public static boolean isSuperAdmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(x -> "ROLE_SUPER_ADMIN".equals(x.getAuthority()));
    }

    public static String usernameOf(Authentication auth) {
        if (auth != null && auth.getPrincipal() instanceof JwtUserDetails u) return u.getUsername();
        return null;
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    private static Long num(Object v) {
        return v == null ? null : Long.valueOf(String.valueOf(v));
    }

    private static Object col(Map<String, Object> row, String name) {
        Object v = row.get(name);
        if (v != null) return v;
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }
}
