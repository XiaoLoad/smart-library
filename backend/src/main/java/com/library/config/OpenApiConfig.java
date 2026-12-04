package com.library.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.responses.ApiResponse;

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

    /**
     * 全局错误响应声明：给每个接口统一追加 401/403 说明，避免逐接口复制模板。
     * 业务性错误码（400 的具体场景）仍留在各接口 @Operation 的 description 中。
     * 免登录接口（/auth/login 等）追加的 401 仅作提示，不构成误导。
     */
    @Bean
    public OperationCustomizer globalErrorDocs() {
        return (op, handlerMethod) -> {
            op.getResponses().addApiResponse("401", new ApiResponse()
                    .description("未登录或 token 缺失/无效/过期；账号已被禁用时同样返回 401。body 为统一 Result 包装（code=401）"));
            op.getResponses().addApiResponse("403", new ApiResponse()
                    .description("已登录但无权限：读者调用管理员接口，或操作他人数据。body 为统一 Result 包装（code=403）"));
            return op;
        };
    }
}
