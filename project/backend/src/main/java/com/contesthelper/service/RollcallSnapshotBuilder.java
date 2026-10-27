package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import java.util.*;

/** The same terminal scores and award policy feed slots and permanent archives. */
public final class RollcallSnapshotBuilder {
    private RollcallSnapshotBuilder() {}

    @SuppressWarnings("unchecked")
    public static RollcallDataAssembler.AssembleResult assemble(RollcallDataAssembler assembler,
            ScoreboardService scoreboard, String content, Contest contest) {
        var result = assembler.assemble(content, contest.getName());
        Map<String, Object> data = result.data();
        List<String> order = (List<String>) data.get("finalOrder");
        Map<String, Object> finals = (Map<String, Object>) data.get("finalResults");
        List<Map<String, Object>> teams = (List<Map<String, Object>>) data.get("teams");
        Map<String, Map<String, Object>> byId = new HashMap<>();
        teams.forEach(team -> byId.put(String.valueOf(team.get("id")), team));
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean grouped = contest.getMedalConfig() != null
                && contest.getMedalConfig().get("groups") instanceof Map<?, ?> groups && !groups.isEmpty();
        for (int i = 0; i < order.size(); i++) {
            String id = order.get(i);
            Map<String, Object> cells = (Map<String, Object>) finals.get(id);
            long solved = cells.values().stream().filter(c -> c instanceof Map<?, ?> m && "SOLVED".equals(m.get("status"))).count();
            String group = String.valueOf(byId.get(id).getOrDefault("group", ""));
            if (grouped && solved > 0 && group.isBlank()) {
                throw ApiException.conflict("分组奖项需要队伍组别；此缓存缺少组别，请重新抓取完整比赛数据");
            }
            rows.add(new LinkedHashMap<>(Map.of("team_id", id, "rank", i + 1, "num_solved", solved, "group", group)));
        }
        Map<String, Object> medals = new LinkedHashMap<>();
        for (var row : scoreboard.calculateMedals(rows, contest.getMedalConfig())) medals.put(String.valueOf(row.get("team_id")), row.get("medal"));
        data.put("medals", medals);
        data.put("awardPolicyVersion", 2);
        return result;
    }
}
