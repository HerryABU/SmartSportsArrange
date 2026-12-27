package com.sports.service.security;

import com.sports.entity.audit.LoginLog;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 异常登录检测：解析浏览器/操作系统/设备，生成设备指纹，与历史成功登录比对。
 *
 * <p>针对「此前没有任何登录日志」的场景：首条成功登录会建立设备基线（firstLogin=true，
 * 前端提示已记录首次登录环境），后续一旦出现不同浏览器/系统/设备即判定为异常登录并告警。</p>
 */
@Slf4j
@Component
public class LoginAnomalyDetector {

    @Data
    public static class ClientEnv {
        private String userAgent = "";
        private String browser = "UNKNOWN";
        private String os = "UNKNOWN";
        private String device = "UNKNOWN";
        private String deviceFingerprint = "";
        private String ip = "UNKNOWN";
    }

    @Data
    public static class LoginRisk {
        private boolean abnormal;
        private boolean firstLogin;
        private String riskLevel = "LOW";
        private String reason = "";
        private String browser;
        private String os;
        private String device;
        private String ip;
        private String deviceFingerprint;
    }

    /** 解析 User-Agent 与来源 IP */
    public ClientEnv parseEnv(String userAgent, String forwardedFor, String realIp, String remoteAddr) {
        ClientEnv env = new ClientEnv();
        String ua = userAgent == null ? "" : userAgent.trim();
        if (ua.length() > 500) ua = ua.substring(0, 500);
        env.setUserAgent(ua);
        String lower = ua.toLowerCase(Locale.ROOT);

        // 浏览器（按特征强度从高到低）
        String browser;
        if (lower.contains("edg/") || lower.contains("edge/")) browser = "Edge";
        else if (lower.contains("opr/") || lower.contains("opera")) browser = "Opera";
        else if (lower.contains("micromessenger")) browser = "WeChat";
        else if (lower.contains("qqbrowser")) browser = "QQBrowser";
        else if (lower.contains("360se") || lower.contains("qihuo")) browser = "360Browser";
        else if (lower.contains("chrome/") || lower.contains("crios/")) browser = "Chrome";
        else if (lower.contains("firefox/") || lower.contains("fxios/")) browser = "Firefox";
        else if (lower.contains("safari/")) browser = "Safari";
        else if (lower.contains("curl/")) browser = "curl";
        else if (lower.contains("postman")) browser = "Postman";
        else browser = ua.isEmpty() ? "UNKNOWN" : "Other";
        env.setBrowser(browser);

        // 操作系统
        String os;
        if (lower.contains("windows nt 10.0") || lower.contains("windows nt 11.0")) os = "Windows 10/11";
        else if (lower.contains("windows")) os = "Windows";
        else if (lower.contains("iphone") || lower.contains("ipad") || lower.contains("ipod")
                || (lower.contains("mac os") && lower.contains("mobile"))) os = "iOS";
        else if (lower.contains("android")) os = "Android";
        else if (lower.contains("mac os x") || lower.contains("macintosh")) os = "macOS";
        else if (lower.contains("linux")) os = "Linux";
        else os = ua.isEmpty() ? "UNKNOWN" : "Other";
        env.setOs(os);

        // 设备形态
        String device;
        if (lower.contains("ipad") || lower.contains("tablet")) device = "TABLET";
        else if (lower.contains("mobile") || lower.contains("android") || lower.contains("iphone")) device = "MOBILE";
        else if (ua.isEmpty()) device = "UNKNOWN";
        else device = "PC";
        env.setDevice(device);

        env.setDeviceFingerprint(fingerprint(browser, os, device));
        env.setIp(resolveIp(forwardedFor, realIp, remoteAddr));
        return env;
    }

    /** 指纹仅由「浏览器 + 操作系统 + 设备形态」构成，避免浏览器小版本升级造成误报 */
    public String fingerprint(String browser, String os, String device) {
        String raw = (browser == null ? "UNKNOWN" : browser) + "|"
                + (os == null ? "UNKNOWN" : os) + "|"
                + (device == null ? "UNKNOWN" : device);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                hex.append(String.format("%02x", digest[i] & 0xff));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    /**
     * 判定登录风险。
     *
     * @param history 该用户此前所有成功登录日志（按时间倒序）
     * @param env     当前登录环境
     */
    public LoginRisk evaluate(List<LoginLog> history, ClientEnv env,
                              long recentFailCountByUser, long recentFailCountByIp) {
        LoginRisk risk = new LoginRisk();
        risk.setBrowser(env.getBrowser());
        risk.setOs(env.getOs());
        risk.setDevice(env.getDevice());
        risk.setIp(env.getIp());
        risk.setDeviceFingerprint(env.getDeviceFingerprint());

        List<String> reasons = new ArrayList<>();

        // 无前置登录日志：建立基线，不误报异常，但标记 firstLogin 供前端提示
        if (history == null || history.isEmpty()) {
            risk.setFirstLogin(true);
            risk.setRiskLevel("LOW");
            risk.setReason("首次登录，已记录当前设备环境作为安全基线");
        } else {
            Set<String> knownFingerprints = history.stream()
                    .map(LoginLog::getDeviceFingerprint)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            Set<String> knownIps = history.stream()
                    .map(LoginLog::getIp)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());

            boolean newDevice = !knownFingerprints.contains(env.getDeviceFingerprint());
            boolean newIp = !knownIps.contains(env.getIp());

            if (newDevice) {
                LoginLog last = history.get(0);
                String desc = "检测到新环境登录：" + env.getBrowser() + " / " + env.getOs()
                        + " / " + env.getDevice() + "（上次：" + last.getBrowser() + " / "
                        + last.getOs() + " / " + last.getDevice() + "）";
                reasons.add(desc);
            }
            if (newDevice && newIp) {
                reasons.add("来源 IP 亦发生变化：" + env.getIp());
            }

            // 近 30 分钟内有其它设备的成功登录 → 并发异地/多设备风险
            LocalDateTime since = LocalDateTime.now().minusMinutes(30);
            Set<String> recentDistinct = history.stream()
                    .filter(l -> l.getCreatedAt() != null && l.getCreatedAt().isAfter(since))
                    .map(LoginLog::getDeviceFingerprint)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (newDevice && recentDistinct.size() >= 1) {
                reasons.add("30 分钟内出现多设备连续登录");
            }

            if (!reasons.isEmpty()) {
                risk.setAbnormal(true);
                risk.setRiskLevel((newDevice && newIp) || recentDistinct.size() >= 1 ? "HIGH" : "MEDIUM");
            } else {
                risk.setRiskLevel("LOW");
            }
        }

        if (recentFailCountByUser >= 3 || recentFailCountByIp >= 5) {
            reasons.add("近期存在多次密码错误尝试（账号 " + recentFailCountByUser
                    + " 次 / 来源 " + recentFailCountByIp + " 次）");
            risk.setAbnormal(true);
            if ("LOW".equals(risk.getRiskLevel())) risk.setRiskLevel("MEDIUM");
        }
        risk.setReason(String.join("；", reasons));
        return risk;
    }

    private String resolveIp(String forwardedFor, String realIp, String remoteAddr) {
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String first = forwardedFor.split(",")[0].trim();
            if (!first.isEmpty()) return first;
        }
        if (realIp != null && !realIp.isBlank()) return realIp.trim();
        return remoteAddr == null || remoteAddr.isBlank() ? "UNKNOWN" : remoteAddr.trim();
    }
}
