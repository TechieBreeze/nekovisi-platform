package com.contesthelper.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DOMjudge Web 客户端工厂 — 对应 domjudge_web.py 的 get_web_client（带缓存）。
 */
@Component
public class DomjudgeWebClientFactory {

    private final Map<Long, DomjudgeWebClient> clients = new ConcurrentHashMap<>();

    /**
     * 获取（或创建）DOMjudge Web 客户端。
     * 缓存键必须同时校验密码：凭据轮换后若仍复用旧密码的客户端，登录会持续失败（B4）。
     */
    public DomjudgeWebClient get(Long configId, String baseUrl, String username, String password) {
        DomjudgeWebClient client = clients.get(configId);
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        String pass = password == null ? "" : password;
        if (client != null
                && client.getBaseUrl().equals(base)
                && client.getUsername().equals(username)
                && client.getPassword().equals(pass)) {
            return client;
        }
        if (client != null) {
            client.close();
        }
        DomjudgeWebClient nc = new DomjudgeWebClient(baseUrl, username, password);
        clients.put(configId, nc);
        return nc;
    }
}
