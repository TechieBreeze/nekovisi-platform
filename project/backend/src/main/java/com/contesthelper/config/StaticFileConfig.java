package com.contesthelper.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 生产模式静态文件服务 — 对应 app/static.py。
 * 开发模式（IS_DEV=true）时前端由 Vite dev server 提供，不注册。
 */
@Configuration
public class StaticFileConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public StaticFileConfig(AppProperties props) {
        this.props = props;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (props.isDev()) {
            return;
        }
        Path bundle = props.bundleDir();
        if (!Files.exists(bundle)) {
            return;
        }
        // /assets（带 hash 的 JS/CSS/图片），长期缓存
        Path assets = bundle.resolve("assets");
        if (Files.isDirectory(assets)) {
            registry.addResourceHandler("/assets/**")
                    .addResourceLocations("file:" + assets + "/")
                    .setCachePeriod(31536000);
        }
        // 其余路径：直接文件或 SPA fallback 到 index.html
        registry.addResourceHandler("/**")
                .addResourceLocations("file:" + bundle + "/")
                .setCachePeriod(0)
                .setUseLastModified(true);
    }

    /** SPA fallback controller：非 /api 且文件不存在的 GET 请求返回 index.html */
    @org.springframework.web.bind.annotation.RestController
    static class SpaFallbackController {
        private final AppProperties props;

        SpaFallbackController(AppProperties props) {
            this.props = props;
        }

        @org.springframework.web.bind.annotation.GetMapping("/{*path}")
        public ResponseEntity<Resource> spaFallback(@org.springframework.web.bind.annotation.PathVariable String path) {
            return serve(path);
        }

        /** 根路径 — 与 FastAPI 的 catch-all 一致，直接返回 index.html */
        @org.springframework.web.bind.annotation.GetMapping("/")
        public ResponseEntity<Resource> root() {
            return serve("");
        }

        private ResponseEntity<Resource> serve(String path) {
            if (props.isDev()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
            }
            String p = path == null ? "" : path;
            // /{*path} 捕获值带前导斜杠，resolve 会当成绝对路径替换 base，需去掉
            if (p.startsWith("/")) {
                p = p.substring(1);
            }
            // API 前缀不回落 index.html（交给 ApiFallbackController / 真实控制器）
            if (p.equals("api") || p.startsWith("api/")) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
            }
            Path bundle = props.bundleDir();
            Path file = bundle.resolve(p).toAbsolutePath().normalize();
            if (!file.startsWith(bundle.toAbsolutePath().normalize())) {
                file = bundle.resolve("index.html");
            }
            if (Files.isRegularFile(file)) {
                ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
                // 带 hash 的静态资源长期缓存（对应原 ResourceHandler 的 cachePeriod）
                if (p.startsWith("assets/")) {
                    builder.header("Cache-Control", "public, max-age=31536000, immutable");
                }
                // 显式设置 Content-Type：实测 ResourceHttpMessageConverter 对 FileSystemResource 的媒体类型探测会落到 application/json
                builder.contentType(MediaTypeFactory.getMediaType(new FileSystemResource(file)).orElse(MediaType.APPLICATION_OCTET_STREAM));
                return builder.body(new FileSystemResource(file));
            }
            Path index = bundle.resolve("index.html");
            if (Files.exists(index)) {
                return ResponseEntity.ok()
                        .contentType(MediaTypeFactory.getMediaType(new FileSystemResource(index)).orElse(MediaType.TEXT_HTML))
                        .body(new FileSystemResource(index));
            }
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
    }

    /**
     * /api/* 未匹配路由兜底 — 对应 FastAPI 无 SPA 兜底时的 404 语义。
     * 生产模式下 /api/* 路径一律返回 404 JSON（不回落 index.html），
     * 避免前端把 API 错误当作页面路由处理。
     */
    @org.springframework.web.bind.annotation.RestController
    static class ApiFallbackController {

        @org.springframework.web.bind.annotation.RequestMapping(value = "/api/**", method = org.springframework.web.bind.annotation.RequestMethod.GET)
        public ResponseEntity<java.util.Map<String, String>> apiFallback() {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("detail", "资源不存在"));
        }
    }
}
