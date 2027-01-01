package com.sports.service.user;

import com.sports.dto.request.LoginRequest;
import com.sports.dto.request.LoginResponse;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.security.jwt.AuthCookieService;
import com.sports.security.jwt.JwtUtil;
import com.sports.saas.service.SaasAccessService;
import com.sports.service.security.LoginAnomalyDetector;
import com.sports.service.security.LoginLogService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final AuthCookieService authCookieService;
    private final LoginLogService loginLogService;
    private final LoginAnomalyDetector anomalyDetector;
    private final SaasAccessService saasAccessService;
    private final JdbcTemplate jdbcTemplate;

    /**
     * 用户登录：JWT 仅通过 HttpOnly Cookie 下发；记录登录日志与异常环境告警。
     *
     * <p>暂停类级长事务：避免 MariaDB REPEATABLE READ 下「先读 sys_user 再写 last_login」
     * 引发 ER1020 快照冲突，也避免 SQLite WAL 下嵌套写锁。</p>
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse login(LoginRequest request, HttpServletRequest httpRequest,
                               HttpServletResponse httpResponse) {
        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new BadCredentialsException("用户名或密码错误"));
        saasAccessService.verifyLogin(request, user);

        LoginAnomalyDetector.ClientEnv env = parseEnv(httpRequest);
        // 失败日志由 AuthController 在外层事务回滚后独立记录，避免 SQLite 嵌套写冲突
        if (!"active".equals(user.getStatus())) {
            throw new RuntimeException("账号已被禁用，请联系管理员");
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BadCredentialsException("用户名或密码错误");
        }

        // 更新最后登录时间：单语句 autocommit 写入且失败降级，绝不阻断登录主流程
        touchLastLogin(user.getId());

        String jti = UUID.randomUUID().toString();
        String accessToken = jwtUtil.generateAccessToken(user.getId(), user.getUsername(), user.getRole(), jti);
        String refreshToken = jwtUtil.generateRefreshToken(user.getId(), user.getUsername(), jti);

        LoginAnomalyDetector.LoginRisk risk = evaluateRisk(user.getId(), env);
        loginLogService.recordSuccess(user, jti, env, risk);
        authCookieService.writeTokens(httpRequest, httpResponse, accessToken, refreshToken,
                jwtUtil.getExpiration(), jwtUtil.getRefreshExpiration());

        log.info("用户 {} 登录成功, env={}/{}/{} ip={} abnormal={}",
                user.getUsername(), env.getBrowser(), env.getOs(), env.getDevice(), env.getIp(), risk.isAbnormal());
        return LoginResponse.builder()
                .expiresIn(jwtUtil.getExpiration())
                .user(userInfo(user))
                .anomaly(toAnomaly(risk))
                .build();
    }

    /** last_login 为展示字段，单语句更新并最多重试 3 次，失败仅告警不影响登录 */
    private void touchLastLogin(Long userId) {
        for (int i = 0; i < 3; i++) {
            try {
                jdbcTemplate.update(
                        "UPDATE sys_user SET last_login=? WHERE id=? AND deleted_at IS NULL",
                        java.sql.Timestamp.valueOf(LocalDateTime.now()), userId);
                return;
            } catch (DataAccessException e) {
                if (i == 2) log.warn("更新 last_login 失败（不影响登录）: {}", e.getMessage());
            }
        }
    }

    /** 登录失败时由 Controller 调用（例如未知用户名） */
    public void recordLoginFailure(String username, HttpServletRequest httpRequest, String reason) {
        try {
            LoginAnomalyDetector.ClientEnv env = parseEnv(httpRequest);
            Long userId = username == null ? null : userRepository.findByUsername(username)
                    .map(User::getId).orElse(null);
            loginLogService.recordFailure(username, userId, env, reason);
        } catch (Exception e) {
            log.warn("记录登录失败日志异常: {}", e.getMessage());
        }
    }

    /**
     * 刷新令牌：从 HttpOnly 刷新 Cookie 读取；已撤销会话（登出/改密/禁用）不得续期。
     */
    public LoginResponse refresh(String refreshToken, HttpServletRequest httpRequest,
                                 HttpServletResponse httpResponse) {
        String token = authCookieService.readRefreshToken(httpRequest, refreshToken);
        if (token == null || !jwtUtil.validateToken(token)) {
            throw com.sports.common.web.BusinessException.unauthorized("刷新令牌无效或已过期");
        }
        String oldJti = jwtUtil.extractJti(token);
        if (loginLogService.isRevoked(oldJti)) {
            throw com.sports.common.web.BusinessException.unauthorized("登录会话已失效，请重新登录");
        }

        Long userId = jwtUtil.extractUserId(token);
        String username = jwtUtil.extractUsername(token);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> com.sports.common.web.BusinessException.unauthorized("用户不存在"));
        if (!"active".equals(user.getStatus())) {
            loginLogService.revokeAllForUser(userId);
            throw com.sports.common.web.BusinessException.forbidden("账号已被禁用");
        }

        LoginAnomalyDetector.ClientEnv env = parseEnv(httpRequest);
        LoginAnomalyDetector.LoginRisk risk = evaluateRisk(userId, env);
        String newJti = UUID.randomUUID().toString();
        String newAccessToken = jwtUtil.generateAccessToken(user.getId(), user.getUsername(), user.getRole(), newJti);
        String newRefreshToken = jwtUtil.generateRefreshToken(user.getId(), user.getUsername(), newJti);
        authCookieService.writeTokens(httpRequest, httpResponse, newAccessToken, newRefreshToken,
                jwtUtil.getExpiration(), jwtUtil.getRefreshExpiration());
        loginLogService.recordRefresh(user, newJti, env, risk);
        // 旧会话令牌立即失效，防止刷新后旧令牌继续可用
        if (oldJti != null && !oldJti.equals(newJti)) {
            loginLogService.revoke(oldJti);
        }

        log.info("用户 {} 刷新令牌成功, env={}/{}", username, env.getBrowser(), env.getOs());
        return LoginResponse.builder()
                .expiresIn(jwtUtil.getExpiration())
                .user(userInfo(user))
                .anomaly(toAnomaly(risk))
                .build();
    }

    /** 退出登录：服务端撤销当前会话 jti 并清除 HttpOnly Cookie */
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        String token = authCookieService.readAccessToken(request);
        if (token != null && jwtUtil.validateToken(token)) {
            String jti = jwtUtil.extractJti(token);
            if (jti != null) {
                loginLogService.revoke(jti);
                log.info("用户 {} 会话已撤销: {}", jwtUtil.extractUsername(token), jti);
            }
        }
        authCookieService.clearTokens(request, response);
    }

    public void changePassword(Long userId, String oldPwd, String newPwd) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("用户不存在"));

        if (!passwordEncoder.matches(oldPwd, user.getPassword())) {
            throw new RuntimeException("原密码错误");
        }
        if (newPwd.length() < 6) {
            throw new RuntimeException("新密码长度不能少于6位");
        }

        user.setPassword(passwordEncoder.encode(newPwd));
        userRepository.save(user);
        // 改密后强制所有已登录会话重新认证
        loginLogService.revokeAllForUser(userId);
        log.info("用户 {} 修改密码成功，已撤销全部登录会话", user.getUsername());
    }

    @Transactional(readOnly = true)
    public LoginResponse.UserInfo getProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("用户不存在"));
        return userInfo(user);
    }

    public LoginResponse.UserInfo updateProfile(Long userId, Map<String, Object> profile) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("用户不存在"));

        if (profile.containsKey("name")) user.setName((String) profile.get("name"));
        if (profile.containsKey("phone")) user.setPhone((String) profile.get("phone"));
        if (profile.containsKey("avatar")) user.setAvatar((String) profile.get("avatar"));

        userRepository.save(user);
        return userInfo(user);
    }

    private LoginAnomalyDetector.ClientEnv parseEnv(HttpServletRequest request) {
        return anomalyDetector.parseEnv(request.getHeader("User-Agent"),
                request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Real-IP"),
                request.getRemoteAddr());
    }

    private LoginAnomalyDetector.LoginRisk evaluateRisk(Long userId, LoginAnomalyDetector.ClientEnv env) {
        long failUser = loginLogService.recentFailCountByUser(userId, 15);
        long failIp = loginLogService.recentFailCountByIp(env.getIp(), 15);
        return anomalyDetector.evaluate(loginLogService.historyForUser(userId), env, failUser, failIp);
    }

    private LoginResponse.AnomalyInfo toAnomaly(LoginAnomalyDetector.LoginRisk risk) {
        return LoginResponse.AnomalyInfo.builder()
                .abnormal(risk.isAbnormal())
                .firstLogin(risk.isFirstLogin())
                .riskLevel(risk.getRiskLevel())
                .reason(risk.getReason())
                .browser(risk.getBrowser())
                .os(risk.getOs())
                .device(risk.getDevice())
                .ip(risk.getIp())
                .build();
    }

    private LoginResponse.UserInfo userInfo(User user) {
        return LoginResponse.UserInfo.builder()
                .id(user.getId())
                .username(user.getUsername())
                .name(user.getName())
                .role(user.getRole())
                .avatar(user.getAvatar())
                .permissions(buildPermissions(user.getRole()))
                .build();
    }

    private List<String> buildPermissions(String role) {
        return switch (role) {
            case "ROLE_SUPER_ADMIN" -> List.of("user:manage", "class:manage", "athlete:manage",
                    "event:manage", "registration:manage", "arrange:manage",
                    "result:manage", "ranking:view", "statistics:view", "excel:manage", "system:manage");
            case "ROLE_TEACHER" -> List.of("class:manage", "athlete:manage", "event:manage",
                    "registration:manage", "arrange:manage", "result:manage",
                    "ranking:view", "statistics:view", "excel:manage");
            case "ROLE_CLASS_TEACHER" -> List.of("athlete:view", "class:view", "registration:manage",
                    "event:view", "arrange:view", "result:view", "ranking:view", "statistics:view");
            case "ROLE_STUDENT" -> List.of("event:view", "arrange:view", "result:view", "ranking:view");
            // 裁判：仅需查看自己的执裁安排与相关赛程/项目信息
            case "ROLE_REFEREE" -> List.of("referee:view", "event:view", "arrange:view", "result:view");
            default -> List.of("event:view", "arrange:view", "result:view", "ranking:view");
        };
    }
}
