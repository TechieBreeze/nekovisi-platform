package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import java.util.*;

/** Independent quotas for each medal, shared by every scoreboard consumer. */
public final class MedalPolicy {
    private MedalPolicy() {}

    public static List<Map<String, Object>> calculate(List<Map<String, Object>> rows, Map<String, Object> config) {
        Map<String, Object> policy = config == null ? Map.of() : config;
        boolean percent = !"count".equals(policy.get("mode"));
        Map<?, ?> groups = policy.get("groups") instanceof Map<?, ?> map ? map : Map.of();
        Map<String, List<Integer>> buckets = new LinkedHashMap<>();
        List<Map<String, Object>> output = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = new LinkedHashMap<>(rows.get(i));
            row.put("medal", null);
            output.add(row);
            if (Boolean.TRUE.equals(row.get("starred"))) {
                continue;
            }
            String group = String.valueOf(row.getOrDefault("group", ""));
            if (number(row.get("rank"), 0) > 0 && number(row.get("num_solved"), 0) > 0
                    && (groups.isEmpty() || groups.containsKey(group))) {
                buckets.computeIfAbsent(groups.isEmpty() ? "" : group, key -> new ArrayList<>()).add(i);
            }
        }
        for (var entry : buckets.entrySet()) {
            List<Integer> indices = entry.getValue();
            indices.sort(Comparator.comparingInt(i -> number(rows.get(i).get("rank"), 0)));
            Map<?, ?> local = groups.get(entry.getKey()) instanceof Map<?, ?> map ? map : Map.of();
            int position = 0;
            for (String medal : List.of("gold", "silver", "bronze")) {
                int fallback = medal.equals("gold") ? 10 : medal.equals("silver") ? 20 : 30;
                int quota = number(local.get(medal), number(policy.get(medal), fallback));
                int count = percent ? (int) Math.ceil(indices.size() * quota / 100.0) : quota;
                int max = number(local.get(medal + "_max"), 0);
                if (max > 0) count = Math.min(count, max);
                for (int n = 0; n < Math.max(0, count) && position < indices.size(); n++) {
                    output.get(indices.get(position++)).put("medal", medal);
                }
            }
        }
        return output;
    }

    public static void validate(Map<String, Object> policy) {
        if (policy.get("mode") != null && !List.of("percent", "count").contains(policy.get("mode"))) {
            throw ApiException.badRequest("奖牌模式必须为 percent 或 count");
        }
        boolean percent = !"count".equals(policy.get("mode"));
        validateQuota(policy, policy, percent);
        if (policy.get("groups") != null && !(policy.get("groups") instanceof Map<?, ?>)) {
            throw ApiException.badRequest("groups 必须是组名到奖项配置的对象");
        }
        if (policy.get("groups") instanceof Map<?, ?> groups) {
            for (var entry : groups.entrySet()) {
                if (String.valueOf(entry.getKey()).isBlank() || !(entry.getValue() instanceof Map<?, ?> local)) {
                    throw ApiException.badRequest("组别奖项配置无效");
                }
                validateQuota(local, policy, percent);
            }
        }
    }

    private static void validateQuota(Map<?, ?> config, Map<?, ?> fallback, boolean percent) {
        int total = 0;
        for (String medal : List.of("gold", "silver", "bronze")) {
            Object value = config.containsKey(medal) ? config.get(medal) : fallback.get(medal);
            int quota = number(value, 0);
            if (!(value instanceof Number n) || n.doubleValue() != quota || quota < 0 || quota > (percent ? 100 : 10000)) {
                throw ApiException.badRequest("奖牌名额必须是范围内的非负整数");
            }
            Object limit = config.get(medal + "_max");
            if (limit != null && (!(limit instanceof Number cap) || cap.doubleValue() != cap.intValue() || cap.intValue() < 0 || cap.intValue() > 10000)) {
                throw ApiException.badRequest("奖牌上限必须是 0 到 10000 的整数");
            }
            total += quota;
        }
        if (percent && total > 100) throw ApiException.badRequest("各奖级独立比例之和不能超过 100%");
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }
}
