package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import com.sports.saas.service.SaasAccessService;
import com.sports.security.jwt.JwtUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** 三级租户组织申请与审核接口。 */
@RestController
@RequestMapping("/api/saas/organizations")
@RequiredArgsConstructor
@Tag(name = "SaaS 组织管理", description = "地区/单位组织申请与服务器管理员审核")
public class SaasOrganizationController {

    private final SaasOrganizationRepository orgRepository;
    private final SaasProperties properties;
    private final UserRepository userRepository;

    @GetMapping
    @Operation(summary = "查询组织列表（超管看全部，地区看下级，单位看自己）")
    public ApiResponse<List<Map<String, Object>>> list() {
        if (!properties.isEnabled()) throw BusinessException.forbidden("SaaS 模式未启用");
        boolean admin = isAdmin();
        Long myOrgId = currentOrgId();
        List<SaasOrganization> rows = admin
                ? orgRepository.findAll()
                : (myOrgId == null ? List.of() : orgRepository.findByParentId(myOrgId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SaasOrganization o : rows) out.add(toMap(o));
        return ApiResponse.success(out);
    }

    @PostMapping("/apply")
    @Operation(summary = "地区或单位组织申请入驻（待服务器管理员审核）")
    public ApiResponse<Map<String, Object>> apply(@RequestBody Map<String, Object> body) {
        if (!properties.isEnabled()) throw BusinessException.forbidden("SaaS 模式未启用");
        String code = str(body.get("code"));
        String name = str(body.get("name"));
        String level = str(body.get("level")).toUpperCase(Locale.ROOT);
        if (code.isEmpty() || name.isEmpty()) throw BusinessException.badRequest("组织代码与名称不能为空");
        if (!SaasOrganization.LEVEL_REGION.equals(level) && !SaasOrganization.LEVEL_UNIT.equals(level)) {
            throw BusinessException.badRequest("仅可申请地区组织（REGION）或单位组织（UNIT）");
        }
        if (orgRepository.existsByCode(code)) throw BusinessException.conflict("组织代码已存在");
        Long parentId = number(body.get("parentId"));
        String parentCode = str(body.get("parentCode"));
        if (parentId != null) {
            SaasOrganization parent = orgRepository.findById(parentId)
                    .orElseThrow(() -> BusinessException.badRequest("上级组织不存在"));
            if (!parentCode.isEmpty() && !parent.getCode().equals(parentCode)) {
                throw BusinessException.badRequest("上级 ID 与上级代码不匹配");
            }
            parentCode = parent.getCode();
        } else if (!parentCode.isEmpty()) {
            SaasOrganization parent = orgRepository.findByCode(parentCode)
                    .orElseThrow(() -> BusinessException.badRequest("上级组织代码不存在"));
            parentId = parent.getId();
        }
        // 单位若仅自己可不填上级；有上级则由上方 parentId / parentCode 校验保证一致性
        // 组织代码（区组织代码）与单位代码分别落库，供下游用户、届与报表直接引用
        String regionCode = SaasOrganization.LEVEL_REGION.equals(level) ? code : parentCode;
        String unitCode = SaasOrganization.LEVEL_UNIT.equals(level) ? code : null;
        SaasOrganization saved = orgRepository.save(SaasOrganization.builder()
                .code(code).name(name).level(level)
                .parentId(parentId).parentCode(parentCode)
                .regionCode(regionCode).unitCode(unitCode)
                .status(SaasOrganization.STATUS_PENDING)
                .contact(str(body.get("contact")))
                .remark(str(body.get("remark")))
                .build());
        return ApiResponse.success("申请已提交，等待服务器管理员审核", toMap(saved));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "服务器管理员审核组织入驻申请")
    public ApiResponse<Map<String, Object>> review(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        SaasOrganization org = orgRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("组织不存在"));
        if (!SaasOrganization.STATUS_PENDING.equals(org.getStatus())) {
            throw BusinessException.badRequest("仅待审核组织可处理");
        }
        boolean approve = Boolean.parseBoolean(String.valueOf(body.getOrDefault("approve", false)));
        org.setStatus(approve ? SaasOrganization.STATUS_ACTIVE : SaasOrganization.STATUS_REJECTED);
        org.setRemark(String.valueOf(body.getOrDefault("reason", org.getRemark() == null ? "" : org.getRemark())));
        orgRepository.save(org);
        return ApiResponse.success("审核已处理", toMap(org));
    }

    private static Map<String, Object> toMap(SaasOrganization o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("code", o.getCode());
        m.put("name", o.getName());
        m.put("level", o.getLevel());
        m.put("parentId", o.getParentId());
        m.put("parentCode", o.getParentCode());
        m.put("regionCode", o.getRegionCode());
        m.put("unitCode", o.getUnitCode());
        m.put("leagueEnabled", Boolean.TRUE.equals(o.getLeagueEnabled()));
        m.put("leagueMeetId", o.getLeagueMeetId());
        m.put("status", o.getStatus());
        m.put("contact", o.getContact());
        m.put("createdAt", o.getCreatedAt());
        return m;
    }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    private static Long number(Object v) {
        if (v == null || String.valueOf(v).isBlank()) return null;
        try { return Long.valueOf(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw BusinessException.badRequest("上级 ID 必须是数字"); }
    }

    private boolean isAdmin() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream()
                .anyMatch(x -> "ROLE_SUPER_ADMIN".equals(x.getAuthority()));
    }

    private Long currentOrgId() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof JwtUserDetails u)) return null;
        return userRepository.findByUsername(u.getUsername()).map(User::getOrgId).orElse(null);
    }
}
