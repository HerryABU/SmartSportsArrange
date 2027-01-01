package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.saas.entity.SaasAsyncTask;
import com.sports.saas.service.SaasAsyncTaskService;
import com.sports.saas.service.SaasExportArchiveService;
import com.sports.saas.service.SaasScopeService;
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
 * 地区组织导出（脱托管）申请、审核、生成与下载接口。
 *
 * <p>申请/下载严格限定自己的组织范围；服务器管理员仅负责审核与按申请组织范围生成，
 * 不得代申请，也不得下载任何地区的数据库包。</p>
 */
@RestController
@RequestMapping("/api/saas/exports")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区导出", description = "申请 / 审核 / 生成 / 有效期下载 / 日志归档")
public class SaasExportController {

    private final SaasExportArchiveService exportService;
    private final SaasAsyncTaskService taskService;
    private final SaasScopeService scopeService;

    @GetMapping
    @Operation(summary = "查询导出申请列表（超管审核列表，地区仅本组织）")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.success(exportService.list(scopeService.resolve(auth())));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_REGION_ADMIN')")
    @Operation(summary = "地区组织申请导出自己的数据库与日志")
    public ApiResponse<Map<String, Object>> request(@RequestBody Map<String, Object> body) {
        SaasScopeService.Scope scope = scopeService.resolve(auth());
        if (scope.organizationId() == null) throw BusinessException.forbidden("请先绑定地区组织");
        // 忽略 body 中可能伪造的 organizationId，只能申请自己组织
        return ApiResponse.success("导出申请已提交，等待服务器管理员审核",
                exportService.requestExport(scope.organizationId(), (String) body.get("format"), currentUsername()));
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
    @Operation(summary = "审核通过后按申请组织范围生成数据库与日志压缩包")
    public ApiResponse<Map<String, Object>> generate(@PathVariable Long id) {
        SaasScopeService.Scope scope = scopeService.scopeOfOrganization(exportService.assertApproved(id));
        return ApiResponse.success("导出包已生成", exportService.generate(id, scope));
    }

    @PostMapping("/{id}/generate-async")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "审核通过后异步生成组织范围导出包，返回任务 ID 供轮询")
    public ApiResponse<Map<String, Object>> generateAsync(@PathVariable Long id) {
        String orgCode = exportService.assertApproved(id);
        SaasScopeService.Scope scope = scopeService.scopeOfOrganization(orgCode);
        Map<String, Object> task = taskService.submit(SaasAsyncTask.TYPE_EXPORT_GENERATE,
                id, orgCode, currentUsername(), () -> exportService.doGenerate(id, scope));
        return ApiResponse.success("异步导出任务已提交", task);
    }

    @GetMapping("/{id}/download")
    @Operation(summary = "下载未过期的本组织导出压缩包")
    public ResponseEntity<InputStreamResource> download(@PathVariable Long id) throws Exception {
        Path path = exportService.download(id, scopeService.resolve(auth()));
        String enc = URLEncoder.encode(path.getFileName().toString(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment;filename=" + enc + ";filename*=UTF-8''" + enc)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(path.toFile().length())
                .body(new InputStreamResource(new FileInputStream(path.toFile())));
    }

    @GetMapping("/logs")
    @Operation(summary = "查询日志目录与分层归档清单（超管全量，地区仅本组织）")
    public ApiResponse<Map<String, Object>> logs() {
        return ApiResponse.success(exportService.logManifest(scopeService.resolve(auth())));
    }

    private Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private String currentUsername() {
        return SaasScopeService.usernameOf(auth());
    }
}
