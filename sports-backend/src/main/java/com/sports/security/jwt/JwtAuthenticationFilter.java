package com.sports.security.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * JWT 认证过滤器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final AuthCookieService authCookieService;
    private final com.sports.service.security.LoginLogService loginLogService;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                     HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {
        String token = authCookieService.readAccessToken(request);

        if (StringUtils.hasText(token) && jwtUtil.validateToken(token)) {
            // Cookie 认证下写操作必须带自定义头，阻断跨站简单表单 CSRF
            if (authCookieService.isCookieAuth(request) && isWriteMethod(request)
                    && !AuthCookieService.CSRF_VALUE.equals(request.getHeader(AuthCookieService.CSRF_HEADER))) {
                log.warn("拒绝缺少 {} 的 Cookie 写请求: {}", AuthCookieService.CSRF_HEADER, request.getRequestURI());
                SecurityContextHolder.clearContext();
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "缺少 CSRF 校验头");
                return;
            }
            try {
                // 服务端会话撤销检查（登出 / 改密 / 禁用账号后立即失效）
                String jti = jwtUtil.extractJti(token);
                if (loginLogService.isRevoked(jti)) {
                    log.info("JWT 会话已撤销: jti={}", jti);
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }

                String username = jwtUtil.extractUsername(token);
                Long userId = jwtUtil.extractUserId(token);
                String role = jwtUtil.extractRole(token);
                if (role == null || role.isBlank()) {
                    log.warn("JWT令牌缺少角色信息, username={}", username);
                    filterChain.doFilter(request, response);
                    return;
                }

                // 构建认证对象：租户管理员（地区/单位）在 SaaS 模式下继承体育老师的业务权限，
                // 真实 role 仍保留在 JwtUserDetails 中用于前端菜单与 SaaS 专属接口鉴权
                List<SimpleGrantedAuthority> authorities = new java.util.ArrayList<>();
                authorities.add(new SimpleGrantedAuthority(role));
                if ("ROLE_REGION_ADMIN".equals(role) || "ROLE_UNIT_ADMIN".equals(role)) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_TEACHER"));
                }

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                new JwtUserDetails(userId, username, role, authorities),
                                null,
                                authorities
                        );
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (Exception e) {
                log.warn("JWT认证处理失败: {}", e.getMessage());
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isWriteMethod(HttpServletRequest request) {
        String m = request.getMethod();
        return !"GET".equalsIgnoreCase(m) && !"HEAD".equalsIgnoreCase(m) && !"OPTIONS".equalsIgnoreCase(m);
    }
}
