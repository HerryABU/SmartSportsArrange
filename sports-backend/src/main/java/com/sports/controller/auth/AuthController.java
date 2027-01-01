package com.sports.controller.auth;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.dto.request.LoginRequest;
import com.sports.dto.request.LoginResponse;
import com.sports.saas.service.SaasAccessService;
import com.sports.security.jwt.JwtUserDetails;
import com.sports.service.user.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 认证控制器
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SaasAccessService saasAccessService;

    /** 登录页据此决定显示双入口（SaaS）还是原版单机构角色选择 */
    @GetMapping("/saas-status")
    public ApiResponse<Map<String, Object>> saasStatus() {
        return ApiResponse.success(saasAccessService.status());
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@RequestBody @Valid LoginRequest request,
                                            HttpServletRequest httpRequest,
                                            HttpServletResponse httpResponse) {
        log.info("用户登录: {}", request.getUsername());
        try {
            LoginResponse response = authService.login(request, httpRequest, httpResponse);
            return ApiResponse.success("登录成功", response);
        } catch (Exception e) {
            authService.recordLoginFailure(request.getUsername(), httpRequest, e.getMessage());
            throw e;
        }
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        log.info("用户登出");
        authService.logout(request, response);
        return ApiResponse.success("登出成功", null);
    }

    @PostMapping("/refresh")
    public ApiResponse<LoginResponse> refresh(@RequestParam(required = false) String refreshToken,
                                              HttpServletRequest httpRequest,
                                              HttpServletResponse httpResponse) {
        log.info("刷新令牌");
        LoginResponse response = authService.refresh(refreshToken, httpRequest, httpResponse);
        return ApiResponse.success("令牌刷新成功", response);
    }

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@RequestBody @Valid Map<String, String> request) {
        Long userId = getCurrentUserId();
        String oldPassword = request.get("oldPassword");
        String newPassword = request.get("newPassword");
        if (oldPassword == null || newPassword == null) {
            throw BusinessException.badRequest("旧密码和新密码不能为空");
        }
        log.info("用户修改密码: userId={}", userId);
        authService.changePassword(userId, oldPassword, newPassword);
        return ApiResponse.success("密码修改成功", null);
    }

    @GetMapping("/profile")
    public ApiResponse<?> getProfile() {
        Long userId = getCurrentUserId();
        log.info("获取用户信息: userId={}", userId);
        return ApiResponse.success(authService.getProfile(userId));
    }

    @PutMapping("/profile")
    public ApiResponse<?> updateProfile(@RequestBody Map<String, Object> profile) {
        Long userId = getCurrentUserId();
        log.info("更新用户信息: userId={}", userId);
        return ApiResponse.success(authService.updateProfile(userId, profile));
    }

    private Long getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof JwtUserDetails userDetails) {
            return userDetails.getUserId();
        }
        throw BusinessException.unauthorized("未登录或登录已过期");
    }

}
