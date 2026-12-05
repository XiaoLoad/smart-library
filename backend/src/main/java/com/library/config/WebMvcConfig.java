package com.library.config;

import com.library.security.JwtInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Paths;

/**
 * Web MVC 配置（CORS + JWT 拦截器注册 + 上传文件静态映射）
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Autowired
    private JwtInterceptor jwtInterceptor;

    @Autowired
    private RateLimitInterceptor rateLimitInterceptor;

    @Value("${app.upload-dir:./uploads}")
    private String uploadDir;

    /** CORS 白名单：逗号分隔的允许来源，默认仅本机前端开发地址 */
    @Value("${app.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String[] allowedOrigins;

    /** OpenAPI 文档开关：主配置默认关闭，仅 dev profile 开启 */
    @Value("${springdoc.api-docs.enabled:false}")
    private boolean apiDocsEnabled;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/auth/login", "/auth/wechat-login", "/error", "/uploads/**",
                        // OpenAPI 文档（springdoc/knife4j）：生产环境由配置整体关闭（springdoc.*.enabled=false），
                        // 关闭后这些路径不再注册，白名单形同虚设，无泄露风险
                        "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/doc.html", "/webjars/**");
        // 文档关闭时，knife4j 的 doc.html 静态壳仍可能被静态资源处理器命中；
        // 这里显式 404，确保生产连 UI 壳都不暴露。
        if (!apiDocsEnabled) {
            registry.addInterceptor(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return false;
                }
            }).addPathPatterns("/doc.html", "/swagger-ui.html", "/swagger-ui/**",
                    "/v3/api-docs/**", "/webjars/**");
        }
        // 限流拦截器须在 JWT 之后注册：依赖 CurrentUser 识别用户身份做限流 key
        registry.addInterceptor(rateLimitInterceptor)
                .addPathPatterns("/**");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 上传的图片以静态资源方式对外访问（无鉴权，img 标签可直接加载）
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + Paths.get(uploadDir).toAbsolutePath().normalize() + "/");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // CORS 收敛为白名单制：仅放行 app.cors.allowed-origins 中配置的精确来源。
        // 网段通配（如 192.168.*）+ allowCredentials(true) 等于对整个私网开放携带凭据的
        // 跨域访问，属安全问题；局域网设备调试请把精确来源逐条加入配置。
        // Token 走 Authorization Header（非 Cookie），allowCredentials 不构成实际放权，
        // 但保持 false 收紧语义，未来引入 Cookie 认证时不留隐患。
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Authorization")
                .allowCredentials(false)
                .maxAge(3600);
    }
}
