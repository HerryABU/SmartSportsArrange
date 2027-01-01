package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.saas.service.SaasOverviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 服务器管理员（super）总览：组织、服务运行、数据库、导出下载、异步任务与入驻上传。 */
@RestController
@RequestMapping("/api/saas/overview")
@RequiredArgsConstructor
@Tag(name = "SaaS 服务器总览", description = "仅服务器管理员可查看全局运行与租户态")
public class SaasOverviewController {

    private final SaasOverviewService overviewService;

    @GetMapping
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "查询服务器管理员总览")
    public ApiResponse<Map<String, Object>> get() {
        return ApiResponse.success(overviewService.overview());
    }
}
