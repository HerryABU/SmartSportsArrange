package com.sports.controller.audit;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.security.jwt.JwtUserDetails;
import com.sports.service.security.LoginLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 登录安全日志接口：普通用户看本人，超管可看全部与异常记录 */
@RestController
@RequestMapping("/api/auth/login-logs")
@RequiredArgsConstructor
public class LoginLogController {

    private final LoginLogService loginLogService;

    @GetMapping
    public ApiResponse<?> mine(@RequestParam(defaultValue = "50") int limit,
                               @RequestParam(defaultValue = "false") boolean abnormalOnly,
                               @RequestParam(defaultValue = "false") boolean all) {
        boolean isAdmin = hasAuthority("ROLE_SUPER_ADMIN");
        if (all && !isAdmin) {
            throw BusinessException.forbidden("仅超级管理员可查看全部登录日志");
        }
        Long userId = currentUserId();
        return ApiResponse.success(loginLogService.list(userId, all && isAdmin, abnormalOnly, limit));
    }

    @GetMapping("/summary")
    public ApiResponse<?> summary() {
        Long userId = currentUserId();
        boolean isAdmin = hasAuthority("ROLE_SUPER_ADMIN");
        Map<String, Object> all = loginLogService.list(userId, isAdmin, false, 500);
        Map<String, Object> abnormal = loginLogService.list(userId, isAdmin, true, 500);
        return ApiResponse.success(Map.of(
                "total", all.get("total"),
                "abnormalCount", abnormal.get("total"),
                "records", all.get("records")
        ));
    }

    private Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof JwtUserDetails u) {
            return u.getUserId();
        }
        throw BusinessException.unauthorized("未登录或登录已过期");
    }

    private boolean hasAuthority(String authority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> authority.equals(a.getAuthority()));
    }
}
