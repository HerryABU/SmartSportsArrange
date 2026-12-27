package com.sports.security.jwt;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 认证 Cookie 服务：浏览器端 JWT 仅经 HttpOnly Cookie 传递，JS 无法读取。
 *
 * <p>保留 Authorization: Bearer 读取能力以兼容脚本/集成调用，但登录接口不再下发明文 token。
 * 访问令牌 Cookie 作用于全站，刷新令牌 Cookie 仅作用于 /api/auth，缩小暴露面。</p>
 */
@Service
public class AuthCookieService {

    public static final String ACCESS_COOKIE = "sports_access_token";
    public static final String REFRESH_COOKIE = "sports_refresh_token";
    /** 自定义头：Cookie 认证下写操作必须携带，阻止跨站简单表单提交（CSRF） */
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_VALUE = "XMLHttpRequest";

    public void writeTokens(HttpServletRequest request, HttpServletResponse response,
                            String accessToken, String refreshToken,
                            long accessExpirationMs, long refreshExpirationMs) {
        boolean secure = isHttps(request);
        String ctx = request.getContextPath() == null ? "" : request.getContextPath();
        addCookie(response, ACCESS_COOKIE, accessToken, ctx + "/", (int) Math.max(1, accessExpirationMs / 1000), secure);
        addCookie(response, REFRESH_COOKIE, refreshToken, ctx + "/api/auth",
                (int) Math.max(1, refreshExpirationMs / 1000), secure);
    }

    public void writeAccessToken(HttpServletRequest request, HttpServletResponse response,
                                 String accessToken, long accessExpirationMs) {
        boolean secure = isHttps(request);
        String ctx = request.getContextPath() == null ? "" : request.getContextPath();
        addCookie(response, ACCESS_COOKIE, accessToken, ctx + "/",
                (int) Math.max(1, accessExpirationMs / 1000), secure);
    }

    public void clearTokens(HttpServletRequest request, HttpServletResponse response) {
        boolean secure = isHttps(request);
        String ctx = request.getContextPath() == null ? "" : request.getContextPath();
        addCookie(response, ACCESS_COOKIE, "", ctx + "/", 0, secure);
        addCookie(response, REFRESH_COOKIE, "", ctx + "/api/auth", 0, secure);
    }

    /** 优先取 HttpOnly Cookie，兼容 Authorization: Bearer */
    public String readAccessToken(HttpServletRequest request) {
        String cookie = readCookie(request, ACCESS_COOKIE);
        if (StringUtils.hasText(cookie)) {
            return cookie;
        }
        String bearer = request.getHeader("Authorization");
        if (StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) {
            return bearer.substring(7).trim();
        }
        return null;
    }

    /** 优先取 HttpOnly 刷新 Cookie，兼容显式参数 */
    public String readRefreshToken(HttpServletRequest request, String fallback) {
        String cookie = readCookie(request, REFRESH_COOKIE);
        if (StringUtils.hasText(cookie)) {
            return cookie;
        }
        return StringUtils.hasText(fallback) ? fallback : null;
    }

    public String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    /** 是否来自 Cookie 认证（用于强制自定义头防 CSRF） */
    public boolean isCookieAuth(HttpServletRequest request) {
        return StringUtils.hasText(readCookie(request, ACCESS_COOKIE));
    }

    private boolean isHttps(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        return proto != null && proto.toLowerCase(java.util.Locale.ROOT).contains("https");
    }

    private void addCookie(HttpServletResponse response, String name, String value,
                           String path, int maxAge, boolean secure) {
        Cookie cookie = new Cookie(name, value == null ? "" : value);
        cookie.setHttpOnly(true);
        cookie.setSecure(secure);
        cookie.setPath(path);
        cookie.setMaxAge(maxAge);
        // SameSite=Lax：跨站 POST 不带 Cookie，兼顾正常站内跳转与 CSRF 防护
        response.addHeader("Set-Cookie", buildSetCookieHeader(cookie, "Lax"));
    }

    /** Servlet 5 的 Cookie 无 SameSite setter，直接拼标准响应头（多次写入以逗号拼接） */
    private String buildSetCookieHeader(Cookie c, String sameSite) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.getName()).append('=').append(c.getValue() == null ? "" : c.getValue());
        sb.append("; Path=").append(c.getPath());
        sb.append("; Max-Age=").append(c.getMaxAge());
        sb.append("; HttpOnly");
        if (c.getSecure()) {
            sb.append("; Secure");
        }
        sb.append("; SameSite=").append(sameSite);
        return sb.toString();
    }
}
