package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.service.SaasAsyncTaskService;
import com.sports.security.jwt.JwtUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** SaaS 异步任务状态查询（服务器管理员与地区管理员可查看相关任务）。 */
@RestController
@RequestMapping("/api/saas/tasks")
@RequiredArgsConstructor
@Tag(name = "SaaS 异步任务", description = "导出生成 / 入驻扫描等异步任务状态与进度")
public class SaasTaskController {

    private final SaasAsyncTaskService taskService;
    private final UserRepository userRepository;

    @GetMapping
    @Operation(summary = "查询异步任务列表（超管看全部，地区看本组织）")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.success(taskService.list(currentOrgCode(), isAdmin()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询单个异步任务进度")
    public ApiResponse<Map<String, Object>> get(@PathVariable Long id) {
        return ApiResponse.success(taskService.get(id));
    }

    private boolean isAdmin() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream()
                .anyMatch(x -> "ROLE_SUPER_ADMIN".equals(x.getAuthority()));
    }

    private String currentOrgCode() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof JwtUserDetails u)) return null;
        return userRepository.findByUsername(u.getUsername()).map(User::getOrgCode).orElse(null);
    }
}
