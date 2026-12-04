package com.library.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 文档全局配置。
 * <p>
 * 全局信息（标题/版本、Bearer JWT 安全方案）统一在此注册，Controller 不散落
 * 任何安全注解：所有接口默认要求 Authorization 头（Bearer token），
 * 在文档 UI 右上角 Authorize 填入登录接口返回的 JWT 即可带凭据调试。
 * 免登录接口（如 /auth/login）由 {@code AuthController} 上的注解单独置空覆盖。
 * <p>
 * 说明：曾计划叠加 knife4j 增强 UI，但其 4.5.0 与 Spring Boot 3.3.5 静态资源
 * 解析不兼容（启动即 ClassNotFoundException），故使用 springdoc 原生 swagger-ui。
 */
@Configuration
public class OpenApiConfig {

    private static final String SECURITY_SCHEME_NAME = "bearerAuth";

    @Bean
    public OpenAPI libraryOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("智慧图书借阅管理系统 API")
                        .description("后端接口文档。除登录/微信登录外，所有接口需携带 Authorization: Bearer {token}；"
                                + "调试时先调用「认证」分组的登录接口获取 token，再点右上角 Authorize 填入。")
                        .version("1.3.0"))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME_NAME))
                .components(new Components().addSecuritySchemes(SECURITY_SCHEME_NAME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .in(SecurityScheme.In.HEADER)
                                .name("Authorization")));
    }
}
