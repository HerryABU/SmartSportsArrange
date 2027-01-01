package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.saas.service.SaasOnboardingService;
import com.sports.saas.service.SaasScopeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/** SaaS 托管上传：地区组织仅可托管自己的数据库包，超管负责安全审核与受控归档。 */
@RestController
@RequestMapping("/api/saas/onboarding")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区入驻", description = "压缩包安全扫描 / 审核 / 受控归档")
public class SaasOnboardingController {

    private final SaasOnboardingService onboardingService;
    private final SaasScopeService scopeService;

    @GetMapping("/capabilities")
    @Operation(summary = "查询当前数据库是否允许地区入驻上传")
    public ApiResponse<Map<String, Object>> capabilities() {
        return ApiResponse.success(onboardingService.capabilities());
    }

    @GetMapping
    @Operation(summary = "入驻申请列表（超管审核列表，地区仅本组织）")
    public ApiResponse<List<Map<String, Object>>> list() {
        SaasScopeService.Scope scope = scopeService.resolve(
                SecurityContextHolder.getContext().getAuthentication());
        return ApiResponse.success(onboardingService.list(
                scope.serverAdmin() ? null : scope.organizationCode(), scope.serverAdmin()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_REGION_ADMIN')")
    @Operation(summary = "上传自己组织同软件数据库压缩包，执行严格安全扫描")
    public ApiResponse<Map<String, Object>> submit(@RequestParam("file") MultipartFile file,
                                                   @RequestParam String organizationCode,
                                                   @RequestParam(required = false) String organizationName,
                                                   @RequestParam(required = false) String contact) {
        SaasScopeService.Scope scope = scopeService.resolve(
                SecurityContextHolder.getContext().getAuthentication());
        if (!scope.owns(organizationCode)) {
            throw BusinessException.forbidden("只能托管自己组织范围的数据库包");
        }
        return ApiResponse.success("压缩包已通过安全扫描，等待服务器管理员审核",
                onboardingService.submit(file, organizationCode, organizationName, contact));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "服务器管理员审核入驻申请")
    public ApiResponse<Map<String, Object>> review(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        boolean approve = Boolean.parseBoolean(String.valueOf(body.getOrDefault("approve", false)));
        return ApiResponse.success("审核已处理",
                onboardingService.review(id, approve, SaasScopeService.usernameOf(
                        SecurityContextHolder.getContext().getAuthentication()), (String) body.get("reason")));
    }
}
