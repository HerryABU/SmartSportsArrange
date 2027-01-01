package com.sports.security.config;

import com.sports.security.jwt.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Spring Security 配置
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    /** 业务编排与 LLM 助手权限：体育老师 + 三级管理员（地区/单位管理员需进入联赛与本单位编排） */
    private static final String[] BUSINESS_AUTHORITIES = {
            "ROLE_TEACHER", "ROLE_SUPER_ADMIN", "ROLE_REGION_ADMIN", "ROLE_UNIT_ADMIN"
    };

    @org.springframework.beans.factory.annotation.Value("${sports.cors.allowed-origins:}")
    private String allowedOrigins;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // ===== 公开访问（无需认证）=====
                        // 静态资源 + 前端 SPA 路由
                        .requestMatchers("/", "/index.html", "/favicon.svg", "/icons.svg").permitAll()
                        .requestMatchers("/assets/**").permitAll()
                        .requestMatchers("/login", "/teacher/**", "/class-teacher/**", "/student/**").permitAll()
                        // 任意 GET 且非 API 的路径放行 —— 兼容反向代理子路径部署（如 /sportmg/login 帽子+SPA 路由）
                        // API 均以 /api 开头，不在此放行范围，仍由下方规则按角色鉴权
                        .requestMatchers(req -> {
                            if (!"GET".equalsIgnoreCase(req.getMethod())) return false;
                            String p = req.getRequestURI();
                            if (p.startsWith("/api/")) return false;
                            if (p.startsWith("/actuator")) return false;
                            return true;
                        }).permitAll()

                        // 公开 API
                        .requestMatchers("/api/auth/login", "/api/auth/saas-status").permitAll()
                        .requestMatchers("/api/auth/refresh").permitAll()
                        .requestMatchers("/api/system/health").permitAll()
                        // 检查更新：仅服务器管理员可调用，其他角色一律无权
                        .requestMatchers("/api/system/update/check").hasAuthority("ROLE_SUPER_ADMIN")
                        // 建站向导（安装后由业务层锁定）
                        .requestMatchers("/api/setup/**").permitAll()
                        .requestMatchers("/swagger-ui/**", "/api-docs/**").permitAll()

                        // 模板下载 - 无需认证
                        .requestMatchers(HttpMethod.GET, "/api/athletes/template").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/system/users/template").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/excel/template/**").permitAll()

                        // ===== 认证用户公共权限（登录即可）=====
                        .requestMatchers("/api/auth/profile").authenticated()
                        .requestMatchers("/api/auth/change-password").authenticated()
                        .requestMatchers("/api/auth/login-logs/**").authenticated()
                        .requestMatchers("/api/auth/logout").authenticated()

                        // ===== 裁判端（ROLE_REFEREE）：查看自己的执裁安排与相关赛程 =====
                        .requestMatchers("/api/referee/**").hasAnyAuthority("ROLE_REFEREE", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")

                        // ===== 学生端 =====
                        .requestMatchers(HttpMethod.GET, "/api/student/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/events/**").hasAnyAuthority("ROLE_REFEREE", "ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/arrange/**").hasAnyAuthority("ROLE_REFEREE", "ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/results/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/ranking/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")

                        // ===== 赛程编排（H1 修复越权：学生可写赛程）=====
                        // 读（含 GET）允许 学生/班主任/老师/超管；写（POST/PUT/DELETE，如 save/auto/clear）仅 老师/超管
                        .requestMatchers(HttpMethod.GET, "/api/schedule/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        // 上一行已放行 GET；本行兜底非 GET 的写操作（save/auto/clear），仅老师/超管可写，不覆盖上一行
                        .requestMatchers("/api/schedule/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== 班主任端 =====
                        .requestMatchers("/api/class-teacher/**").hasAnyAuthority("ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/registrations/**").hasAnyAuthority("ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/athletes/**").hasAnyAuthority("ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/classes/**").hasAnyAuthority("ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/statistics/**").hasAnyAuthority("ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        // 入场式得分：班主任可查，班主任端（现场报名）亦需读
                        .requestMatchers(HttpMethod.GET, "/api/parade-score/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")

                        // 自定义项目区：班主任/学生可查项目列表与得分，写（新建/编辑/删除项目）仅老师/超管
                        .requestMatchers(HttpMethod.GET, "/api/custom-project/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/custom-project/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // 秩序册：预览（GET）全校可读，目录/细则的编排与其导出仅体育老师与超管
                        .requestMatchers(HttpMethod.GET, "/api/order-book/**").hasAnyAuthority("ROLE_STUDENT", "ROLE_CLASS_TEACHER", "ROLE_TEACHER", "ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/order-book/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== 体育老师端 - 管理 =====
                        .requestMatchers("/api/classes/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/athletes/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/events/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/arrange/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/results/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/ranking/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/statistics/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/excel/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/parade-score/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== 体育老师可访问的系统配置 =====
                        // 运动会日程（日期/时段/年级顺序/串行并行）与编排规则由体育老师调整
                        .requestMatchers("/api/system/config/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/scoring-rule/**", "/api/system/number-rule/**",
                                "/api/system/app-config/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/grades/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/meet-schedule/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/grade-order/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/arrange-rule/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        // 命名预设方案（编排顺序 / 项目模板）：体育老师可维护
                        .requestMatchers("/api/system/order-presets/**").hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/system/template-presets/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== 数据一致性校验（U10/B15）：体育老师及以上 =====
                        .requestMatchers("/api/validate/**").hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== 大语言模型助手（流式辅助编排 / 秩序册改写 / Markdown 转 Word）=====
                        .requestMatchers(HttpMethod.GET, "/api/llm/status", "/api/llm/prompts")
                            .hasAnyAuthority(BUSINESS_AUTHORITIES)
                        .requestMatchers("/api/llm/config", "/api/llm/prompts/**")
                            .hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/llm/**")
                            .hasAnyAuthority(BUSINESS_AUTHORITIES)

                        // ===== SaaS 租户管理（审核/生成由 @PreAuthorize 限超管）=====
                        .requestMatchers("/api/saas/**")
                            .hasAnyAuthority("ROLE_SUPER_ADMIN", "ROLE_REGION_ADMIN", "ROLE_UNIT_ADMIN")

                        // ===== 超级管理员独有（用户管理 / 数据库迁移 / 备份 / 审计日志） =====
                        .requestMatchers("/api/system/**").hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/db-migration/**").hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/backup/**").hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers("/api/audit/**").hasAuthority("ROLE_SUPER_ADMIN")

                        // 其他所有请求需要认证
                        .anyRequest().authenticated()
                )
                // 未认证访问受保护 API 必须返回 401（而非 Spring 默认的 403），前端据此清会话并跳登录
                .exceptionHandling(ex -> ex.authenticationEntryPoint((req, res, authEx) ->
                        res.sendError(jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED, "未登录或登录已过期")))
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * 显式声明 CORS 策略 —— 反向代理下必须配，否则「 CorsFilter 拿不到任何允许的源 → 带 Origin
     * 的请求一律 403 」。
     *
     * 触发点很隐蔽：构建产物里 <script type="module" crossorigin> / <link rel="stylesheet"
     * crossorigin> 会让浏览器给同源的 JS/CSS 也带上 Origin 头（普通 XHR 同源请求不带）。
     * 本机直连时 Origin(scheme/host/port) 与 Spring 眼里的请求地址天然一致，DefaultCorsProcessor
     * 走 isSameOriginRequest 直接放行；一挂到 cpolar 这类 https 代理后面，Spring 眼里的地址还是
     * http://x:8080（除非开了 forward-headers-strategy），两者不再同源 → 被判跨域 → 403，
     * 结果就是「首页能开、但 JS/CSS 全 403、整页白屏」。
     *
     * 允许的源用 pattern 而不是写死域名：部署域名（cpolar 随机子域 / 自有域名 / 本地）不定，
     * 写死任何一家都会把其他入口挡在门外。同源请求本来就走 isSameOriginRequest 放行，
     * 这里放通配只影响跨源场景（如另一域名里嵌 iframe 调本系统接口）。
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        // HttpOnly Cookie + allowCredentials 下绝不能用通配源：任意站点都能带凭据跨域读响应。
        // 同源请求由 Spring 的 isSameOriginRequest 直接放行（配合 server.forward-headers-strategy=FRAMEWORK，
        // 反向代理 https 入口也能正确识别为同源），只有确需跨源部署时才在 sports.cors.allowed-origins 显式列出。
        if (allowedOrigins != null && !allowedOrigins.isBlank()) {
            for (String origin : allowedOrigins.split(",")) {
                String trimmed = origin.trim();
                if (!trimmed.isEmpty()) cfg.addAllowedOrigin(trimmed);
            }
        }
        cfg.setAllowCredentials(true);
        cfg.addAllowedHeader("*");
        cfg.addAllowedMethod("*");
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }
}
