package com.flowgo.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI 文档：带上 Bearer 认证，Swagger UI 里能直接调通受保护接口。 */
@Configuration
public class OpenApiConfig {

    private static final String SCHEME = "bearerAuth";

    @Bean
    public OpenAPI approvalCenterOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("企业工单池与坐席抢单系统 API")
                        .version("1.0.0")
                        .description("抢单核心链路：Redis Lua 原子闸 + DB 条件更新兜底 + 两层幂等"))
                .components(new Components().addSecuritySchemes(SCHEME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME));
    }
}
