package com.sports.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 登录响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponse {

    /** HttpOnly Cookie 模式下不再向 JS 返回明文令牌（仅保留字段兼容旧调用方） */
    private String accessToken;
    private String refreshToken;
    private long expiresIn;
    private UserInfo user;
    /** 登录风险与异常环境判定 */
    private AnomalyInfo anomaly;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AnomalyInfo {
        private boolean abnormal;
        private boolean firstLogin;
        private String riskLevel;
        private String reason;
        private String browser;
        private String os;
        private String device;
        private String ip;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserInfo {
        private Long id;
        private String username;
        private String name;
        private String role;
        private String avatar;
        private List<String> permissions;
    }
}
