package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OJ 榜单适配器工厂 — 根据 oj_type 返回对应适配器实例。
 * 对应 Python services/oj_scoreboard_factory.py。
 *
 * 添加新 OJ 支持时，只需：
 * 1. 创建实现 OjScoreboardBase.OjScoreboardAdapter 的类
 * 2. 在本工厂构造器（或 registerAdapter）中注册
 */
@Component
public class OjScoreboardFactory {

    /** 适配器注册表：oj_type -> adapter 实例 — 对应 _ADAPTERS */
    private final Map<String, OjScoreboardBase.OjScoreboardAdapter> adapters = new LinkedHashMap<>();

    public OjScoreboardFactory(OjScoreboardDomjudge domjudgeAdapter) {
        // 注册表：oj_type -> adapter class
        adapters.put("domjudge", domjudgeAdapter);
    }

    /**
     * 根据 OJ 类型获取对应的榜单适配器 — 对应 get_scoreboard_adapter。
     *
     * @throws ApiException 不支持的 OJ 类型
     */
    public OjScoreboardBase.OjScoreboardAdapter getScoreboardAdapter(String ojType) {
        OjScoreboardBase.OjScoreboardAdapter adapter = adapters.get(ojType);
        if (adapter == null) {
            String supported = String.join(", ", adapters.keySet());
            throw ApiException.badRequest("不支持的 OJ 类型: " + ojType + "（支持: " + supported + "）");
        }
        return adapter;
    }

    /** 动态注册新的适配器（插件化扩展用）— 对应 register_adapter */
    public void registerAdapter(String ojType, OjScoreboardBase.OjScoreboardAdapter adapter) {
        adapters.put(ojType, adapter);
    }
}
