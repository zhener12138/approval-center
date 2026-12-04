package com.flowgo.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS。
 *
 * <p>只对本地演示页放开，且**不写 allowedHeaders("*")**——显式列出
 * Authorization / Content-Type / X-Request-Id。原因是抢单接口依赖
 * X-Request-Id 做幂等，如果浏览器预检被拦，前端会直接报跨域错误，
 * 而不是报"缺参数"，排查方向会跑偏。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "X-Request-Id")
                .exposedHeaders("X-Trace-Id")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
