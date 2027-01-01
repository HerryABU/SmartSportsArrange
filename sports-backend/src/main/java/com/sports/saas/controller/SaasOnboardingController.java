package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.service.SaasOnboardingService;
import com.sports.security.jwt.JwtUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/saas/onboarding")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区入驻", description = "压缩包安全扫描 / 审核 / 受控归档")
public class SaasOnboardingController {

    private final SaasOnboardingService onboardingService;
    private final UserRepository userRepository;

    @GetMapping("/capabilities")
    @Operation(summary = "查询当前数据库是否允许地区入驻上传")
    public ApiResponse<Map<String, Object>> capabilities() {
        return ApiResponse.success(onboardingService.capabilities());
    }

    @GetMapping
    @Operation(summary = "入驻申请列表")
    public ApiResponse<List<Map<String, Object>>> list() {
        boolean admin = isAdmin();
        String orgCode = admin ? null : currentOrgCode();
        return ApiResponse.success(onboardingService.list(orgCode, admin));
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN','ROLE_REGION_ADMIN')")
    @Operation(summary = "上传既有同软件数据库压缩包，执行严格安全扫描")
    public ApiResponse<Map<String, Object>> submit(@RequestParam("file") MultipartFile file,
                                                   @RequestParam String organizationCode,
                                                   @RequestParam(required = false) String organizationName,
                                                   @RequestParam(required = false) String contact) {
        return ApiResponse.success("压缩包已通过安全扫描，等待服务器管理员审核",
                onboardingService.submit(file, organizationCode, organizationName, contact));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "服务器管理员审核入驻申请")
    public ApiResponse<Map<String, Object>> review(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        boolean approve = Boolean.parseBoolean(String.valueOf(body.getOrDefault("approve", false)));
        return ApiResponse.success("审核已处理",
                onboardingService.review(id, approve, currentUsername(), (String) body.get("reason")));
    }

    private Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private boolean isAdmin() {
        Authentication a = auth();
        return a != null && a.getAuthorities().stream()
                .anyMatch(x -> "ROLE_SUPER_ADMIN".equals(x.getAuthority()));
    }

    private String currentUsername() {
        Authentication a = auth();
        if (a != null && a.getPrincipal() instanceof JwtUserDetails u) return u.getUsername();
        return "system";
    }

    private String currentOrgCode() {
        Authentication a = auth();
        if (a == null || !(a.getPrincipal() instanceof JwtUserDetails u)) return null;
        return userRepository.findByUsername(u.getUsername()).map(User::getOrgCode).orElse(null);
    }
}
