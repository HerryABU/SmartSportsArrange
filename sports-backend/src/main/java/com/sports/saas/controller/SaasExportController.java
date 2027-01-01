package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.saas.entity.SaasAsyncTask;
import com.sports.saas.service.SaasAsyncTaskService;
import com.sports.saas.service.SaasExportArchiveService;
import com.sports.security.jwt.JwtUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.io.FileInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 地区组织导出申请、审核、生成与下载接口（管理模式独立页面使用）。
 */
@RestController
@RequestMapping("/api/saas/exports")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区导出", description = "申请 / 审核 / 生成 / 有效期下载 / 日志归档")
public class SaasExportController {

    private final SaasExportArchiveService exportService;
    private final SaasAsyncTaskService taskService;
    private final UserRepository userRepository;

    @GetMapping
    @Operation(summary = "查询导出申请列表（超管看全部，地区看本组织）")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.success(exportService.list(currentOrgId(), isServerAdmin()));
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN','ROLE_REGION_ADMIN')")
    @Operation(summary = "地区组织申请导出全部内容")
    public ApiResponse<Map<String, Object>> request(@RequestBody Map<String, Object> body) {
        Long orgId = currentOrgId();
        if (orgId == null && isServerAdmin()) {
            Object o = body.get("organizationId");
            orgId = o == null ? null : Long.valueOf(String.valueOf(o));
        }
        if (orgId == null) throw BusinessException.badRequest("请先绑定地区组织");
        return ApiResponse.success("导出申请已提交，等待服务器管理员审核",
                exportService.requestExport(orgId, (String) body.get("format"), currentUsername()));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "服务器管理员审核导出申请")
    public ApiResponse<Map<String, Object>> review(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        boolean approve = Boolean.parseBoolean(String.valueOf(body.getOrDefault("approve", false)));
        return ApiResponse.success("审核已处理",
                exportService.review(id, approve, currentUsername(), (String) body.get("reason")));
    }

    @PostMapping("/{id}/generate")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "审核通过后生成数据库与日志压缩包（同步）")
    public ApiResponse<Map<String, Object>> generate(@PathVariable Long id) {
        return ApiResponse.success("导出包已生成", exportService.generate(id));
    }

    @PostMapping("/{id}/generate-async")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "审核通过后异步生成导出包，返回任务 ID 供轮询")
    public ApiResponse<Map<String, Object>> generateAsync(@PathVariable Long id) {
        String orgCode = exportService.assertApproved(id);
        Map<String, Object> task = taskService.submit(SaasAsyncTask.TYPE_EXPORT_GENERATE,
                id, orgCode, currentUsername(), () -> exportService.doGenerate(id));
        return ApiResponse.success("异步导出任务已提交", task);
    }

    @GetMapping("/{id}/download")
    @Operation(summary = "下载未过期的导出压缩包")
    public ResponseEntity<InputStreamResource> download(@PathVariable Long id) throws Exception {
        Path path = exportService.download(id, currentOrgId(), isServerAdmin());
        String enc = URLEncoder.encode(path.getFileName().toString(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment;filename=" + enc + ";filename*=UTF-8''" + enc)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(path.toFile().length())
                .body(new InputStreamResource(new FileInputStream(path.toFile())));
    }

    @GetMapping("/logs")
    @Operation(summary = "查询日志目录与分层归档清单")
    public ApiResponse<Map<String, Object>> logs() {
        return ApiResponse.success(exportService.logManifest(isServerAdmin()));
    }

    private Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private boolean isServerAdmin() {
        Authentication a = auth();
        return a != null && a.getAuthorities().stream()
                .anyMatch(x -> "ROLE_SUPER_ADMIN".equals(x.getAuthority()));
    }

    private String currentUsername() {
        Authentication a = auth();
        if (a != null && a.getPrincipal() instanceof JwtUserDetails u) return u.getUsername();
        return "system";
    }

    private Long currentOrgId() {
        Authentication a = auth();
        if (a == null || !(a.getPrincipal() instanceof JwtUserDetails u)) return null;
        return userRepository.findByUsername(u.getUsername()).map(User::getOrgId).orElse(null);
    }
}
