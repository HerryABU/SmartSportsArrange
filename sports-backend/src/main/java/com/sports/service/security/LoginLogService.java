package com.sports.service.security;

import com.sports.entity.audit.LoginLog;
import com.sports.entity.user.User;
import com.sports.repository.audit.LoginLogRepository;
import com.sports.repository.user.UserRepository;
import com.sports.service.notification.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 登录日志与令牌撤销服务：记录成功/失败/刷新/登出，异常登录站内告警，提供本人与超管查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginLogService {

    private final LoginLogRepository repository;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final LoginAnomalyDetector detector;

    /** 记录一次成功登录，异常时发送站内通知（与登录共用事务，避免 SQLite WAL 下嵌套写冲突） */
    @Transactional(propagation = Propagation.REQUIRED)
    public LoginLog recordSuccess(User user, String jti, LoginAnomalyDetector.ClientEnv env,
                                  LoginAnomalyDetector.LoginRisk risk) {
        LoginLog entry = base(user.getId(), user.getUsername(), user.getRole(), "SUCCESS", env);
        entry.setJti(jti);
        entry.setRiskLevel(risk.getRiskLevel());
        entry.setIsAbnormal(risk.isAbnormal());
        entry.setAnomalyReason(risk.getReason());
        LoginLog saved = repository.save(entry);
        if (risk.isAbnormal()) {
            notifyAnomaly(user, env, risk);
        }
        return saved;
    }

    /** 记录一次失败登录（密码错误/账号禁用） */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String username, Long userId, LoginAnomalyDetector.ClientEnv env, String reason) {
        try {
            LoginLog entry = base(userId, username, null, "FAILED", env);
            entry.setIsAbnormal(true);
            entry.setRiskLevel("MEDIUM");
            entry.setAnomalyReason(reason == null ? "登录失败" : reason);
            repository.save(entry);
        } catch (Exception e) {
            log.warn("写登录失败日志异常: {}", e.getMessage());
        }
    }

    /** 记录令牌刷新（jti 变更，同样检测环境突变；与刷新共用事务） */
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordRefresh(User user, String jti, LoginAnomalyDetector.ClientEnv env,
                              LoginAnomalyDetector.LoginRisk risk) {
        try {
            LoginLog entry = base(user.getId(), user.getUsername(), user.getRole(), "REFRESH", env);
            entry.setJti(jti);
            entry.setRiskLevel(risk.getRiskLevel());
            entry.setIsAbnormal(risk.isAbnormal());
            entry.setAnomalyReason(risk.getReason());
            repository.save(entry);
            if (risk.isAbnormal()) {
                notifyAnomaly(user, env, risk);
            }
        } catch (Exception e) {
            log.warn("写令牌刷新日志异常: {}", e.getMessage());
        }
    }

    /** 当前访问令牌是否已被服务端撤销（登出 / 改密 / 禁用账号） */
    @Transactional(readOnly = true)
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) return true;
        return repository.findFirstByJtiOrderByCreatedAtDesc(jti)
                .map(l -> Boolean.TRUE.equals(l.getRevoked()))
                .orElse(false);
    }

    @Transactional
    public void revoke(String jti) {
        if (jti == null || jti.isBlank()) return;
        repository.revokeByJti(jti, LocalDateTime.now());
    }

    /** 修改密码 / 禁用账号后强制该用户所有会话重新登录 */
    @Transactional
    public void revokeAllForUser(Long userId) {
        if (userId == null) return;
        repository.revokeAllByUserId(userId);
    }

    /** 用户最近一次成功登录时间（登录主流程不再回写 sys_user.last_login，展示以此为权威） */
    @Transactional(readOnly = true)
    public LocalDateTime lastLoginAt(Long userId) {
        if (userId == null) return null;
        return repository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "SUCCESS")
                .map(LoginLog::getCreatedAt).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<LoginLog> historyForUser(Long userId) {
        if (userId == null) return List.of();
        return repository.findTop200ByUserIdAndStatusOrderByCreatedAtDesc(userId, "SUCCESS");
    }

    @Transactional(readOnly = true)
    public long recentFailCountByUser(Long userId, int minutes) {
        if (userId == null) return 0;
        return repository.countByUserIdAndStatusAndCreatedAtAfter(userId, "FAILED",
                LocalDateTime.now().minusMinutes(minutes));
    }

    @Transactional(readOnly = true)
    public long recentFailCountByIp(String ip, int minutes) {
        if (ip == null || ip.isBlank()) return 0;
        return repository.countByIpAndStatusAndCreatedAtAfter(ip, "FAILED", LocalDateTime.now().minusMinutes(minutes));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(Long userId, boolean allUsers, boolean abnormalOnly, int limit) {
        int size = Math.max(1, Math.min(limit, 500));
        PageRequest page = PageRequest.of(0, size);
        List<LoginLog> logs;
        if (abnormalOnly) {
            logs = repository.findAllByIsAbnormalTrueOrderByCreatedAtDesc(page);
        } else {
            logs = repository.findAllByOrderByCreatedAtDesc(page);
        }
        if (!allUsers && userId != null) {
            logs = logs.stream().filter(l -> Objects.equals(l.getUserId(), userId)).collect(Collectors.toList());
        }
        long abnormalCount = logs.stream().filter(l -> Boolean.TRUE.equals(l.getIsAbnormal())).count();
        return Map.of("records", logs.stream().map(this::toMap).collect(Collectors.toList()),
                "total", logs.size(), "abnormalCount", abnormalCount);
    }

    private Map<String, Object> toMap(LoginLog l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("userId", l.getUserId());
        m.put("username", l.getUsername());
        m.put("role", l.getRole());
        m.put("status", l.getStatus());
        m.put("ip", l.getIp());
        m.put("browser", l.getBrowser());
        m.put("os", l.getOs());
        m.put("device", l.getDevice());
        m.put("deviceFingerprint", l.getDeviceFingerprint());
        m.put("riskLevel", l.getRiskLevel());
        m.put("isAbnormal", Boolean.TRUE.equals(l.getIsAbnormal()));
        m.put("anomalyReason", l.getAnomalyReason());
        m.put("revoked", Boolean.TRUE.equals(l.getRevoked()));
        m.put("createdAt", l.getCreatedAt());
        m.put("loggedOutAt", l.getLoggedOutAt());
        return m;
    }

    private LoginLog base(Long userId, String username, String role, String status,
                          LoginAnomalyDetector.ClientEnv env) {
        return LoginLog.builder()
                .userId(userId)
                .username(username)
                .role(role)
                .status(status)
                .ip(env.getIp())
                .userAgent(env.getUserAgent())
                .browser(env.getBrowser())
                .os(env.getOs())
                .device(env.getDevice())
                .deviceFingerprint(env.getDeviceFingerprint())
                .createdAt(LocalDateTime.now())
                .build();
    }

    private void notifyAnomaly(User user, LoginAnomalyDetector.ClientEnv env, LoginAnomalyDetector.LoginRisk risk) {
        try {
            String title = "异常登录提醒（" + risk.getRiskLevel() + "）";
            String content = "账号 " + user.getUsername() + " 于 " + LocalDateTime.now()
                    + " 在 " + env.getBrowser() + " / " + env.getOs() + " / " + env.getDevice()
                    + "（IP " + env.getIp() + "）登录。" + risk.getReason()
                    + " 若非本人操作，请立即修改密码。";
            notificationService.notifyUser(user.getId(), title, content, "SECURITY");
            notificationService.notifyRole("ROLE_SUPER_ADMIN", title, content, "SECURITY");
        } catch (Exception e) {
            log.warn("发送异常登录通知失败: {}", e.getMessage());
        }
    }

    /** 供 AuthService 在禁用用户时撤销会话 */
    public User findUser(Long userId) {
        return userRepository.findById(userId).orElse(null);
    }
}
