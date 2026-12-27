package com.sports.controller.system;

import com.sports.common.web.ApiResponse;
import com.sports.service.system.GitHubUpdateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * GitHub Release 自动更新接口。
 *
 * <ul>
 *   <li>{@code GET  /api/system/update/check}：检查最新版本（公开只读，60 秒缓存，force=true 强制刷新）；</li>
 *   <li>{@code POST /api/system/update/download}：下载最新版 jar 到 data/updates（仅超管）；</li>
 *   <li>{@code POST /api/system/update/apply}：安装并自动重启（仅超管）。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/system/update")
@RequiredArgsConstructor
public class UpdateController {

    private final GitHubUpdateService updateService;

    @GetMapping("/check")
    public ApiResponse<Map<String, Object>> check(@RequestParam(defaultValue = "false") boolean force) {
        return ApiResponse.success(updateService.check(force));
    }

    @PostMapping("/download")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public ApiResponse<Map<String, Object>> download() {
        return ApiResponse.success(updateService.download());
    }

    @PostMapping("/apply")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public ApiResponse<Map<String, Object>> apply() {
        try {
            return ApiResponse.success(updateService.apply());
        } catch (Exception e) {
            log.warn("[update] 安装更新失败: {}", e.getMessage());
            return ApiResponse.error(500, "安装更新失败：" + e.getMessage());
        }
    }
}
