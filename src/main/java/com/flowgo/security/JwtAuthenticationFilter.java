package com.flowgo.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 解析 Bearer token，写入 SecurityContext。
 *
 * <p>这个过滤器只在解析成功时设置认证；解析失败**不直接返回 401**，
 * 而是留给 SecurityFilterChain 判断——因为有些接口（登录、注册、健康检查）
 * 本来就不需要 token。过滤器提前拒绝会让白名单接口也走不通。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;

    public JwtAuthenticationFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            Claims claims = jwtUtil.parseOrNull(header.substring(7));
            if (claims != null) {
                long userId = ((Number) claims.get("uid")).longValue();
                long deptId = ((Number) claims.get("dept")).longValue();
                List<String> perms = jwtUtil.permissionsOf(claims);
                UserPrincipal principal = new UserPrincipal(userId, deptId, perms);
                var authorities = perms.stream()
                        .map(SimpleGrantedAuthority::new)
                        .toList();
                var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            // 线程复用：不清理会让下一个请求带着上一个用户的身份，这是最危险的一类串号
            SecurityContextHolder.clearContext();
        }
    }
}
