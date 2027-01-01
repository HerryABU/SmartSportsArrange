package com.sports.security.config;

import com.sports.security.jwt.JwtAuthenticationFilter;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 反向代理（cpolar / nginx SSL）与 HttpOnly Cookie 认证下的安全配置回归测试。
 *
 * <p>纯单测，不启 Spring 上下文：钉住「代理下必须开的两条配置」以及 Cookie 认证后的 CORS 收紧策略。
 *
 * <p>背景：本系统前端产物带 {@code crossorigin} 的 module script，浏览器会给<strong>同源</strong>的
 * JS/CSS 请求也带上 {@code Origin} 头。挂到 {@code https://xxx.cpolar.cn} 后面时，Origin 是 https、
 * 后端若自认 http://host:8080 就会被判跨域 → 403 → 整页白屏。因此 application.yml 必须开
 * {@code server.forward-headers-strategy=FRAMEWORK}，由 Spring 按 X-Forwarded-* 识别同源；
 * 同源请求直接放行，无需放宽跨域白名单。
 *
 * <p>启用 HttpOnly Cookie 后，CORS 绝不能配 {@code *}（任意站点都能带凭据跨域读响应），
 * 也不再需要暴露 {@code Authorization} 响应头（JWT 只走 Cookie）。仅在前后端分域部署时，
 * 通过 {@code sports.cors.allowed-origins} 显式列出可信源。
 */
class SecurityConfigProxyTest {

    /** 任意 cpolar 随机子域都属于未显式配置的跨域来源。 */
    private static final String PROXY_ORIGIN = "https://abc123.rpc.cpolar.top";

    private final SecurityConfig config = new SecurityConfig((JwtAuthenticationFilter) null);

    private final CorsConfigurationSourceHolder holder =
            new CorsConfigurationSourceHolder(config);

    private CorsConfiguration corsFor(String path) {
        CorsConfiguration cfg = holder.of(path);
        assertNotNull(cfg, "CORS 配置不能为空（等于 .cors(cors -> {}) 的空配置，代理下必 403）");
        return cfg;
    }

    private static Field allowedOriginsField() throws Exception {
        Field field = SecurityConfig.class.getDeclaredField("allowedOrigins");
        field.setAccessible(true);
        return field;
    }

    private static void setAllowedOrigins(SecurityConfig config, String value) throws Exception {
        allowedOriginsField().set(config, value);
    }

    private static String getAllowedOrigins(SecurityConfig config) throws Exception {
        return (String) allowedOriginsField().get(config);
    }

    @Test
    @DisplayName("默认仅同源：未配置白名单时拒绝任意跨域源，配置后精确放行")
    void allowsOnlySameOriginByDefaultOrExplicitWhitelist() throws Exception {
        CorsConfiguration cfg = corsFor("/**");
        assertNull(cfg.checkOrigin(PROXY_ORIGIN),
                "HttpOnly Cookie 下不得放行未配置的跨域源：" + PROXY_ORIGIN);
        assertNull(cfg.checkOrigin("https://sports.example.com"));
        assertNull(cfg.checkOrigin("http://192.168.1.10:8080"));

        String original = getAllowedOrigins(config);
        try {
            setAllowedOrigins(config, "https://sports.example.com, https://admin.example.com");
            CorsConfiguration configured = new CorsConfigurationSourceHolder(config).of("/**");
            assertNotNull(configured.checkOrigin("https://sports.example.com"));
            assertNotNull(configured.checkOrigin("https://admin.example.com"));
            assertNull(configured.checkOrigin(PROXY_ORIGIN), "白名单之外的来源仍应拒绝");
        } finally {
            setAllowedOrigins(config, original);
        }
    }

    @Test
    @DisplayName("不暴露 Authorization：JWT 仅走 HttpOnly Cookie，不向 JS 暴露令牌")
    void doesNotExposeAuthorizationHeader() {
        List<String> exposed = corsFor("/**").getExposedHeaders();
        assertNull(exposed, "Cookie 认证下不应暴露 Authorization 响应头：" + exposed);
    }

    @Test
    @DisplayName("带 credentials 的配置集必须通过 Spring 校验（allowCredentials + 显式源组合）")
    void credentialsConfigurationIsValid() throws Exception {
        CorsConfiguration cfg = corsFor("/**");
        assertTrue(cfg.getAllowCredentials(), "代理下带凭据的同源/白名单请求会被拒");
        assertDoesNotThrow(cfg::validateAllowCredentials,
                "allowCredentials 与允许源的组合非法，启动期就会抛");
        String original = getAllowedOrigins(config);
        try {
            setAllowedOrigins(config, "https://sports.example.com");
            assertDoesNotThrow(new CorsConfigurationSourceHolder(config).of("/**")::validateAllowCredentials);
        } finally {
            setAllowedOrigins(config, original);
        }
    }

    @Test
    @DisplayName("application.yml 开启 forward-headers-strategy：同源代理下 assets 不再 403")
    void applicationDeclaresForwardHeadersStrategy() throws Exception {
        Path yml = Path.of("src", "main", "resources", "application.yml");
        assertTrue(Files.exists(yml), "找不到 " + yml);
        String text = Files.readString(yml);
        assertTrue(text.contains("forward-headers-strategy"),
                "application.yml 缺少 server.forward-headers-strategy，"
                        + "Spring 不识别 X-Forwarded-*，代理下 Origin(scheme=https) 与后端自认(http) 判跨域 → 白屏");
        assertTrue(text.lines().anyMatch(l -> l.trim().startsWith("forward-headers-strategy:")),
                "forward-headers-strategy 必须写在 server 块下");
        assertTrue(text.contains("allowed-origins: \"\""),
                "默认跨域白名单应为空（仅同源），不可配 *");
    }

    @Test
    @DisplayName("源码里不再留 .cors(cors -> {}) 空配置（回归钉子）")
    void sourceHasNoEmptyCorsConfig() throws Exception {
        Path p = Path.of("src", "main", "java", "com", "sports", "security", "config", "SecurityConfig.java");
        assertTrue(Files.exists(p), "找不到 " + p);
        assertTrue(Files.readString(p).contains("corsConfigurationSource()"),
                "SecurityConfig 又退回空 CORS 配置了（代理下 assets 会 403 白屏）");
    }

    /** 只借 corsConfigurationSource() 拿注册好的配置，避免为了读一行配置拉起整个 HttpSecurity。 */
    private static final class CorsConfigurationSourceHolder {
        private final UrlBasedCorsConfigurationSource source;

        CorsConfigurationSourceHolder(SecurityConfig config) {
            this.source = (UrlBasedCorsConfigurationSource) config.corsConfigurationSource();
        }

        CorsConfiguration of(String path) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            return source.getCorsConfiguration(req);
        }
    }
}
