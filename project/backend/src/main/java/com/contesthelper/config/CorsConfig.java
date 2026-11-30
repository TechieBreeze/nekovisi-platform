package com.contesthelper.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 开发模式 CORS — 允许 Vite dev server（对应 main.py 中的 CORSMiddleware）。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public CorsConfig(AppProperties props) {
        this.props = props;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (props.isDev()) {
            // dev 模式：允许 Vite 默认端口的 localhost 与 127.0.0.1
            registry.addMapping("/**")
                    .allowedOrigins("http://localhost:5173", "http://127.0.0.1:5173")
                    .allowedMethods("*")
                    .allowedHeaders("*")
                    .allowCredentials(true);
            return;
        }
        // prod 模式（R11-C-005 修复）：仅当管理员显式配置时启用 CORS
        java.util.List<String> origins = props.getCorsAllowedOrigins();
        if (origins == null || origins.isEmpty()) {
            return; // 默认 deny：同源部署或反代场景，不注册任何 CORS 映射
        }
        registry.addMapping("/**")
                .allowedOrigins(origins.toArray(new String[0]))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", "Authorization", "X-API-Key")
                .allowCredentials(true);
    }
}
