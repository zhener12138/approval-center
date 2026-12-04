package com.flowgo.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.common.api.Result;
import com.flowgo.common.api.TraceContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.nio.charset.StandardCharsets;

/**
 * 安全配置。
 *
 * <p>几个刻意的选择：
 * <ul>
 *   <li><b>无状态 + 关闭 CSRF</b>：token 走 Authorization 头而不是 Cookie，
 *       CSRF 攻击的前提（浏览器自动带凭证）不成立，开着反而要前端额外处理。</li>
 *   <li><b>401 走 JSON 不走默认登录页</b>：前后端分离下，默认的 formLogin 跳转
 *       会让前端拿到一坨 HTML，无法用状态码判断该不该刷新 token。</li>
 *   <li><b>BCrypt 强度 10</b>：默认值。调到 12 会让登录接口在低配机器上
 *       变成 300ms 级操作，而 10 已经远超普通字典攻击的成本。</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, ObjectMapper objectMapper) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.objectMapper = objectMapper;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/auth/**", "/actuator/health", "/actuator/info",
                                "/swagger-ui/**", "/v3/api-docs/**",
                                // 静态抢单控制台：页面本身不含数据，能打开不代表能操作，
                                // 页面里每个接口调用照样要 Bearer token。放行的只是那个 HTML 文件。
                                "/", "/index.html", "/favicon.ico").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                writeJson(response, 401, ErrorCode.UNAUTHORIZED, "未登录或凭证已失效"))
                        .accessDeniedHandler((request, response, deniedException) ->
                                writeJson(response, 403, ErrorCode.FORBIDDEN, "无权访问该资源")))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private void writeJson(jakarta.servlet.http.HttpServletResponse response,
                           int httpStatus, ErrorCode code, String message) throws java.io.IOException {
        response.setStatus(httpStatus);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(
                Result.fail(code, message + " (traceId: " + TraceContext.currentTraceId() + ")")));
    }
}
