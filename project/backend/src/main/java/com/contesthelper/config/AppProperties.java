package com.contesthelper.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 应用路径与运行模式配置 — 对应 Python app/config.py。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "contesthelper")
public class AppProperties {

    /** 数据目录（可写，用户数据）— 对应 get_data_dir() */
    private String dataDir;

    /** 是否开发模式 — 对应 IS_DEV */
    private boolean dev = true;

    /** 可选 API 鉴权密钥 — 设置后所有 /api/* 请求需携带 X-API-Key 头（W1） */
    private String apiKey = "";

    /** 初始管理员密码 — 环境变量 ADMIN_PASSWORD；users 表无管理员时用于创建 admin（prod 下缺失则启动失败） */
    private String adminPassword = "";

    /** 数据目录 Path */
    public Path dataDirPath() {
        Path p = Paths.get(dataDir);
        p.toFile().mkdirs();
        return p;
    }

    /** 工具插件目录 — 对应 get_tools_dir() */
    public Path toolsDir() {
        Path p = dataDirPath().resolve("tools");
        p.toFile().mkdirs();
        return p;
    }

    /** 资料文件目录 — 对应 get_files_dir() */
    public Path filesDir() {
        Path p = dataDirPath().resolve("files");
        p.toFile().mkdirs();
        return p;
    }

    /** 前端静态资源目录 — 对应 get_bundle_dir()（开发模式由 Vite 提供） */
    public Path bundleDir() {
        return dataDirPath().getParent().resolve("frontend").resolve("dist");
    }

    /**
     * 生产模式 CORS 允许的 Origin 列表 — R11-C-005 修复。
     *
     * <p>配置项：{@code contesthelper.cors-allowed-origins}，环境变量 {@code CONTESTHELPER_CORS_ALLOWED_ORIGINS}。
     * 多个 origin 用逗号分隔（如 {@code "https://contest.example.com,https://admin.example.com"}）。
     *
     * <p>语义：
     * - dev 模式：忽略此选项，始终允许 {@code http://localhost:5173}（CorsConfig 行为不变）。
     * - prod 模式：默认空列表 → 不注册 CORS 映射 → 浏览器跨源请求一律被拒（同源或反代场景）。
     *   配置非空则 → 仅这些 origin 允许跨源。
     *
     * <p>为什么默认 deny：项目默认前端与后端同源部署（Spring Boot 托管 bundleDir，
     * 前端访问相对 URL），跨源需求应通过反代解决。误开 CORS 会让任意站点在用户
     * 已登录后可用 CSRF 调内部 API。
     */
    private java.util.List<String> corsAllowedOrigins = new java.util.ArrayList<>();

    public java.util.List<String> getCorsAllowedOrigins() {
        return corsAllowedOrigins;
    }

    public void setCorsAllowedOrigins(java.util.List<String> corsAllowedOrigins) {
        this.corsAllowedOrigins = corsAllowedOrigins == null ? new java.util.ArrayList<>() : corsAllowedOrigins;
    }
}
