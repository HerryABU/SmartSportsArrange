package com.sports.security.jwt;

import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import com.sports.service.user.AuthService;

/**
 * JWT 工具类
 */
@Slf4j
@Component
public class JwtUtil {

    private final SecretKey secretKey;
    private final long expiration;
    private final long refreshExpiration;

    public JwtUtil(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration}") long expiration,
            @Value("${jwt.refresh-expiration}") long refreshExpiration) {
        this.secretKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
        this.expiration = expiration;
        this.refreshExpiration = refreshExpiration;
    }

    /** 访问令牌有效期（毫秒），供 AuthService 回传前端，避免与配置脱钩（M8 修复） */
    public long getExpiration() {
        return expiration;
    }

    /** 刷新令牌有效期（毫秒） */
    public long getRefreshExpiration() {
        return refreshExpiration;
    }

    /**
     * 生成访问令牌
     */
    public String generateAccessToken(Long userId, String username, String role) {
        return generateAccessToken(userId, username, role, java.util.UUID.randomUUID().toString());
    }

    /** 生成带会话标识 jti 的访问令牌（jti 用于登出/改密后服务端失效） */
    public String generateAccessToken(Long userId, String username, String role, String jti) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("username", username);
        claims.put("role", role);
        claims.put("jti", jti);

        return Jwts.builder()
                .claims(claims)
                .subject(username)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(secretKey)
                .compact();
    }

    /**
     * 生成刷新令牌
     */
    public String generateRefreshToken(Long userId, String username) {
        return generateRefreshToken(userId, username, java.util.UUID.randomUUID().toString());
    }

    public String generateRefreshToken(Long userId, String username, String jti) {
        return Jwts.builder()
                .subject(username)
                .claim("userId", userId)
                .claim("jti", jti)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + refreshExpiration))
                .signWith(secretKey)
                .compact();
    }

    /** 会话标识，用于服务端令牌撤销与登录日志关联 */
    public String extractJti(String token) {
        try {
            return extractAllClaims(token).get("jti", String.class);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 从令牌中提取用户名
     */
    public String extractUsername(String token) {
        return extractAllClaims(token).getSubject();
    }

    /**
     * 从令牌中提取用户ID
     */
    public Long extractUserId(String token) {
        Object val = extractAllClaims(token).get("userId");
        if (val instanceof Number n) return n.longValue();
        return val != null ? Long.parseLong(val.toString()) : null;
    }

    /**
     * 从令牌中提取角色
     */
    public String extractRole(String token) {
        return extractAllClaims(token).get("role", String.class);
    }

    /**
     * 解析令牌
     */
    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * 验证令牌
     */
    public boolean validateToken(String token) {
        try {
            extractAllClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("JWT验证失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 判断令牌是否过期
     */
    public boolean isTokenExpired(String token) {
        try {
            return extractAllClaims(token).getExpiration().before(new Date());
        } catch (JwtException e) {
            return true;
        }
    }
}
