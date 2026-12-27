package com.sports.entity.audit;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 登录与安全日志：记录每次登录的浏览器/系统/设备/IP/风险判定，并保存已签发令牌的 jti 以支持服务端登出失效。
 * 采用冗余文本字段（不建外键），与 AuditLog 一致，避免删除用户后日志失效。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "login_log", indexes = {
        @Index(name = "idx_login_user", columnList = "userId"),
        @Index(name = "idx_login_created", columnList = "createdAt"),
        @Index(name = "idx_login_jti", columnList = "jti"),
        @Index(name = "idx_login_abnormal", columnList = "isAbnormal")
})
public class LoginLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 登录用户 ID（失败登录时若用户名存在也可记录） */
    @Column
    private Long userId;

    @Column(length = 100)
    private String username;

    @Column(length = 50)
    private String role;

    /** SUCCESS / FAILED / LOGOUT / REFRESH */
    @Column(length = 20, nullable = false)
    private String status;

    /** 来源 IP（优先 X-Forwarded-For / X-Real-IP） */
    @Column(length = 100)
    private String ip;

    @Column(length = 500)
    private String userAgent;

    @Column(length = 50)
    private String browser;

    @Column(length = 50)
    private String os;

    /** PC / MOBILE / TABLET / UNKNOWN */
    @Column(length = 20)
    private String device;

    /** 由浏览器+系统+设备+UA 归一化生成的设备指纹 */
    @Column(length = 64)
    private String deviceFingerprint;

    /** LOW / MEDIUM / HIGH */
    @Column(length = 20)
    @Builder.Default
    private String riskLevel = "LOW";

    @Column
    @Builder.Default
    private Boolean isAbnormal = false;

    @Column(length = 500)
    private String anomalyReason;

    /** 当前访问令牌/刷新令牌共享的 jti，登出或改密时据此撤销 */
    @Column(length = 100)
    private String jti;

    @Column
    @Builder.Default
    private Boolean revoked = false;

    @Column(nullable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column
    private LocalDateTime loggedOutAt;
}
