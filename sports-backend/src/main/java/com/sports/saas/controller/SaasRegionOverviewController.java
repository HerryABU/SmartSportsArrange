package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.saas.service.SaasRegionOverviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 地区管理员工作台：本地区下属单位、联赛、导出与入驻态。 */
@RestController
@RequestMapping("/api/saas/region-overview")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区工作台", description = "地区管理员专属聚合视图")
public class SaasRegionOverviewController {

    private final SaasRegionOverviewService regionOverviewService;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ROLE_REGION_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "查询地区管理员工作台")
    public ApiResponse<Map<String, Object>> get() {
        return ApiResponse.success(regionOverviewService.overview());
    }
}
