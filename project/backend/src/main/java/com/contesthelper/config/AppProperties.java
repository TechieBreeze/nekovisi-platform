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
}
