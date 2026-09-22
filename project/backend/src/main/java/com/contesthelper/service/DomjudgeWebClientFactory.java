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

    public DomjudgeWebClient get(Long configId, String baseUrl, String username, String password) {
        DomjudgeWebClient client = clients.get(configId);
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        if (client != null
                && client.getBaseUrl().equals(base)
                && client.getUsername().equals(username)) {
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
