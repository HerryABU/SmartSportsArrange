package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.saas.service.SaasAsyncTaskService;
import com.sports.saas.service.SaasScopeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** SaaS 异步任务状态查询（超管监控全部，地区仅见本组织任务）。 */
@RestController
@RequestMapping("/api/saas/tasks")
@RequiredArgsConstructor
@Tag(name = "SaaS 异步任务", description = "导出生成 / 入驻扫描等异步任务状态与进度")
public class SaasTaskController {

    private final SaasAsyncTaskService taskService;
    private final SaasScopeService scopeService;

    @GetMapping
    @Operation(summary = "查询异步任务列表（超管看全部，地区看本组织）")
    public ApiResponse<List<Map<String, Object>>> list() {
        SaasScopeService.Scope scope = scopeService.resolve(
                SecurityContextHolder.getContext().getAuthentication());
        if (scope.serverAdmin()) return ApiResponse.success(taskService.list(null, true));
        if (scope.organizationCode() == null) return ApiResponse.success(List.of());
        return ApiResponse.success(taskService.list(scope.organizationCode(), false));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询单个异步任务进度（仅本组织）")
    public ApiResponse<Map<String, Object>> get(@PathVariable Long id) {
        SaasScopeService.Scope scope = scopeService.resolve(
                SecurityContextHolder.getContext().getAuthentication());
        Map<String, Object> task = taskService.get(id);
        if (!scope.serverAdmin() && !scope.owns((String) task.get("organizationCode"))) {
            throw BusinessException.forbidden("只能查看自己组织范围的异步任务");
        }
        return ApiResponse.success(task);
    }
}
