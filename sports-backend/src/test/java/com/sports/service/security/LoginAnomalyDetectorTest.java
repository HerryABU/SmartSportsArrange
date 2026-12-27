package com.sports.service.security;

import com.sports.entity.audit.LoginLog;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LoginAnomalyDetectorTest {

    private final LoginAnomalyDetector detector = new LoginAnomalyDetector();

    private static final String CHROME_WIN =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String FIREFOX_MAC =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:133.0) Gecko/20100101 Firefox/133.0";
    private static final String WECHAT_IOS =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 MicroMessenger/8.0.50";

    @Test
    void parseEnvRecognizesBrowserOsAndDevice() {
        LoginAnomalyDetector.ClientEnv win = detector.parseEnv(CHROME_WIN, null, null, "127.0.0.1");
        assertEquals("Chrome", win.getBrowser());
        assertEquals("Windows 10/11", win.getOs());
        assertEquals("PC", win.getDevice());
        assertEquals("127.0.0.1", win.getIp());
        assertEquals(detector.fingerprint("Chrome", "Windows 10/11", "PC"), win.getDeviceFingerprint());

        LoginAnomalyDetector.ClientEnv ios = detector.parseEnv(WECHAT_IOS, "1.2.3.4, 10.0.0.1", null, "127.0.0.1");
        assertEquals("WeChat", ios.getBrowser());
        assertEquals("iOS", ios.getOs());
        assertEquals("MOBILE", ios.getDevice());
        assertEquals("1.2.3.4", ios.getIp());

        LoginAnomalyDetector.ClientEnv mac = detector.parseEnv(FIREFOX_MAC, null, "5.6.7.8", "127.0.0.1");
        assertEquals("Firefox", mac.getBrowser());
        assertEquals("macOS", mac.getOs());
        assertEquals("5.6.7.8", mac.getIp());
    }

    @Test
    void firstLoginBuildsBaselineWithoutFalseAlarm() {
        LoginAnomalyDetector.ClientEnv env = detector.parseEnv(CHROME_WIN, null, null, "10.0.0.1");
        LoginAnomalyDetector.LoginRisk risk = detector.evaluate(List.of(), env, 0, 0);
        assertTrue(risk.isFirstLogin());
        assertFalse(risk.isAbnormal());
        assertEquals("LOW", risk.getRiskLevel());
    }

    @Test
    void sameEnvironmentDoesNotAlarm() {
        LoginAnomalyDetector.ClientEnv env = detector.parseEnv(CHROME_WIN, null, null, "10.0.0.1");
        LoginAnomalyDetector.LoginRisk risk = detector.evaluate(List.of(history(env, "10.0.0.1", LocalDateTime.now().minusDays(2))), env, 0, 0);
        assertFalse(risk.isFirstLogin());
        assertFalse(risk.isAbnormal());
        assertEquals("LOW", risk.getRiskLevel());
    }

    @Test
    void differentBrowserOrOsTriggersAbnormalLogin() {
        LoginAnomalyDetector.ClientEnv oldEnv = detector.parseEnv(CHROME_WIN, null, null, "10.0.0.1");
        LoginAnomalyDetector.ClientEnv newEnv = detector.parseEnv(FIREFOX_MAC, null, null, "10.0.0.1");
        LoginAnomalyDetector.LoginRisk risk = detector.evaluate(
                List.of(history(oldEnv, "10.0.0.1", LocalDateTime.now().minusDays(1))), newEnv, 0, 0);
        assertTrue(risk.isAbnormal());
        assertEquals("MEDIUM", risk.getRiskLevel());
        assertTrue(risk.getReason().contains("新环境登录"));
        assertTrue(risk.getReason().contains("Firefox"));

        // 同一时间窗口内另有 IP 变化 → 高风险
        LoginAnomalyDetector.ClientEnv ipEnv = detector.parseEnv(FIREFOX_MAC, null, null, "203.0.113.9");
        LoginAnomalyDetector.LoginRisk high = detector.evaluate(
                List.of(history(oldEnv, "10.0.0.1", LocalDateTime.now().minusHours(1))), ipEnv, 0, 0);
        assertEquals("HIGH", high.getRiskLevel());
        assertTrue(high.getReason().contains("来源 IP 亦发生变化"));
    }

    @Test
    void repeatedFailuresRaiseRisk() {
        LoginAnomalyDetector.ClientEnv env = detector.parseEnv(CHROME_WIN, null, null, "10.0.0.1");
        LoginAnomalyDetector.LoginRisk risk = detector.evaluate(
                List.of(history(env, "10.0.0.1", LocalDateTime.now().minusDays(1))), env, 3, 0);
        assertTrue(risk.isAbnormal());
        assertTrue(risk.getReason().contains("多次密码错误"));
    }

    private LoginLog history(LoginAnomalyDetector.ClientEnv env, String ip, LocalDateTime at) {
        return LoginLog.builder()
                .status("SUCCESS")
                .browser(env.getBrowser())
                .os(env.getOs())
                .device(env.getDevice())
                .deviceFingerprint(env.getDeviceFingerprint())
                .ip(ip)
                .createdAt(at)
                .build();
    }
}
