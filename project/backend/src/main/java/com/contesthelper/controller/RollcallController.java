package com.contesthelper.controller;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.service.EventFeedService;
import com.contesthelper.service.RollcallDataAssembler;
import com.contesthelper.service.RollcallSlotService;
import com.contesthelper.service.ScoreboardCacheService;
import com.contesthelper.service.ScoreboardService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 滚榜路由 —— 供独立播放台（/rc-play）使用。
 *
 * <p><b>职责划分</b>：后端只做「把某场比赛的数据变成播放台能吃的形状」+
 * 「存/取 4 个快照槽位」。播放时序、动画、排名计算全在前端内核
 * （resolverKernel.ts，对齐 icpctools 官方 ResolverLogic 语义）。
 *
 * <p><b>端点</b>：
 * <pre>
 * GET  /api/rollcall/slots                     列出 4 个槽位
 * GET  /api/rollcall/slots/{n}                 读槽位完整数据
 * DELETE /api/rollcall/slots/{n}               清空槽位
 * POST /api/rollcall/preview                   拉 OJ 实时数据 → 播放台数据（不入槽）
 * POST /api/rollcall/snapshot                  拉 OJ 实时数据 → 存入指定槽位
 * POST /api/rollcall/snapshot/{n}              从缓存（draft/last_good）组装并入槽
 * </pre>
 */
@RestController
@RequestMapping("/api/rollcall")
public class RollcallController {

    private final ContestRepository contests;
    private final ScoreboardService scoreboardService;
    private final EventFeedService eventFeedService;
    private final ScoreboardCacheService scoreboardCacheService;
    private final RollcallDataAssembler assembler;
    private final RollcallSlotService slotService;

    public RollcallController(ContestRepository contests,
                              ScoreboardService scoreboardService,
                              EventFeedService eventFeedService,
                              ScoreboardCacheService scoreboardCacheService,
                              RollcallDataAssembler assembler,
                              RollcallSlotService slotService) {
        this.contests = contests;
        this.scoreboardService = scoreboardService;
        this.eventFeedService = eventFeedService;
        this.scoreboardCacheService = scoreboardCacheService;
        this.assembler = assembler;
        this.slotService = slotService;
    }

    // ==================== 槽位 ====================

    /** 列出 4 个槽位。前端设置页的数据源下拉直接渲染这个。 */
    @GetMapping("/slots")
    public List<RollcallSlotService.SlotMeta> listSlots() {
        return slotService.listSlots();
    }

    /** 读一个槽位的完整滚榜数据。空槽返回 404。 */
    @GetMapping("/slots/{slot}")
    public Map<String, Object> readSlot(@PathVariable int slot) {
        RollcallSlotService.SlotContent c = slotService.readSlot(slot);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", c.meta());
        out.put("data", c.data());
        return out;
    }

    @DeleteMapping("/slots/{slot}")
    public ResponseEntity<Void> clearSlot(@PathVariable int slot) {
        slotService.clearSlot(slot);
        return ResponseEntity.noContent().build();
    }

    // ==================== 实时组装 ====================

    /**
     * 拉 OJ 实时数据 → 播放台数据（不写盘、不入槽）。
     *
     * <p>用于「设置页点开始滚榜，播放台立刻出画面」。会**顺手存成 draft**，
     * 这样万一现场网络断了，槽位里还有一份可用的。
     */
    @PostMapping("/preview/{contestId}")
    public Map<String, Object> previewContest(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        Map<String, Object> rendered = eventFeedService.renderEventFeed(contestId, null);
        String content = String.valueOf(rendered.get("content"));

        // 顺手存 draft（失败不阻塞：draft 只是现场兜底）
        try {
            var raw = scoreboardService.fetchScoreboardFromOj(contestId, false);
            var payload = scoreboardService.buildScoreboardData(contestId, false, raw);
            @SuppressWarnings("unchecked")
            List<String> warn = rendered.get("warnings") instanceof List<?> l ? (List<String>) l : List.of();
            scoreboardCacheService.saveDraft(contestId, payload, content, warn);
        } catch (Exception e) {
            // 拉榜单失败不影响滚榜（event feed 已经有全部素材）
        }

        RollcallDataAssembler.AssembleResult r = assembleForContest(content, contest);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", "live");
        out.put("contestId", contestId);
        out.put("contestName", contest.getName());
        out.put("data", r.data());
        out.put("warnings", r.warnings());
        out.put("freeze_enabled", r.freezeEnabled());
        out.put("pending_count", r.pendingCount());
        return out;
    }

    /**
     * 拉 OJ 实时数据并存入指定槽位。
     *
     * <p>槽位被占用且未传 overwrite=true 时返回 409 —— 现场换比赛时误覆盖
     * 会丢掉刚存好的快照，这个保护不能省。
     */
    @PostMapping("/snapshot/{contestId}")
    public Map<String, Object> snapshot(@PathVariable Long contestId,
                                        @RequestParam int slot,
                                        @RequestParam(defaultValue = "false") boolean overwrite) {
        Contest contest = requireContest(contestId);
        Map<String, Object> rendered = eventFeedService.renderEventFeed(contestId, null);
        String content = String.valueOf(rendered.get("content"));

        // 存 draft（现场兜底）
        try {
            var raw = scoreboardService.fetchScoreboardFromOj(contestId, false);
            var payload = scoreboardService.buildScoreboardData(contestId, false, raw);
            @SuppressWarnings("unchecked")
            List<String> warn = rendered.get("warnings") instanceof List<?> l ? (List<String>) l : List.of();
            scoreboardCacheService.saveDraft(contestId, payload, content, warn);
        } catch (Exception ignored) {
            // 同 preview：存 draft 失败不阻塞入槽
        }

        RollcallDataAssembler.AssembleResult r = assembleForContest(content, contest);
        RollcallSlotService.SlotMeta meta = slotService.writeSlot(
                slot, contestId, contest.getName(), r.data(), overwrite,
                r.freezeEnabled(), r.pendingCount());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", meta);
        out.put("warnings", r.warnings());
        out.put("freeze_enabled", r.freezeEnabled());
        out.put("pending_count", r.pendingCount());
        return out;
    }

    /**
     * 从已有缓存（draft / last_good）组装并入槽 —— 不连 OJ。
     *
     * <p>用途：比赛已经结束、OJ 关了，但之前抓过数据；或者现场网络不通，
     * 靠之前存下的 draft 滚榜。
     */
    @PostMapping("/snapshot-from-cache/{contestId}")
    public Map<String, Object> snapshotFromCache(@PathVariable Long contestId,
                                                 @RequestParam int slot,
                                                 @RequestParam(defaultValue = "last_good") String source,
                                                 @RequestParam(defaultValue = "false") boolean overwrite) {
        Contest contest = requireContest(contestId);
        String ndjson = readCachedEventFeed(contestId, source);
        RollcallDataAssembler.AssembleResult r = assembleForContest(ndjson, contest);
        RollcallSlotService.SlotMeta meta = slotService.writeSlot(
                slot, contestId, contest.getName(), r.data(), overwrite,
                r.freezeEnabled(), r.pendingCount());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", meta);
        out.put("warnings", r.warnings());
        out.put("freeze_enabled", r.freezeEnabled());
        out.put("pending_count", r.pendingCount());
        out.put("source", source);
        return out;
    }

    // ==================== 辅助 ====================

    /** Freeze award assignments with the data, using the same contest policy as the scoreboard. */
    @SuppressWarnings("unchecked")
    private RollcallDataAssembler.AssembleResult assembleForContest(String content, Contest contest) {
        RollcallDataAssembler.AssembleResult r = assembler.assemble(content, contest.getName());
        Map<String, Object> data = r.data();
        List<String> order = (List<String>) data.get("finalOrder");
        Map<String, Object> finals = (Map<String, Object>) data.get("finalResults");
        List<Map<String, Object>> teams = (List<Map<String, Object>>) data.get("teams");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            String id = order.get(i);
            Map<String, Object> team = teams.stream().filter(t -> id.equals(t.get("id"))).findFirst().orElseThrow();
            Map<String, Object> cells = (Map<String, Object>) finals.get(id);
            long solved = cells.values().stream().filter(c -> c instanceof Map<?, ?> m && "SOLVED".equals(m.get("status"))).count();
            rows.add(new LinkedHashMap<>(Map.of("team_id", id, "rank", i + 1, "num_solved", solved,
                    "group", team.getOrDefault("group", ""))));
        }
        Map<String, Object> medals = new LinkedHashMap<>();
        for (Map<String, Object> row : scoreboardService.calculateMedals(rows, contest.getMedalConfig())) {
            medals.put(String.valueOf(row.get("team_id")), row.get("medal"));
        }
        data.put("medals", medals);
        return r;
    }

    private String readCachedEventFeed(Long contestId, String source) {
        String fileName = "draft".equals(source)
                ? ScoreboardCacheService.DRAFT_EVENT_FEED
                : ScoreboardCacheService.LAST_GOOD_EVENT_FEED;
        Path p = scoreboardCacheService.getCacheDir(contestId).resolve(fileName);
        if (!Files.exists(p)) {
            throw ApiException.notFound("没有 " + source + " 缓存的 event feed（" + p.getFileName()
                    + "）。请先调用 /api/contests/" + contestId + "/scoreboard/fetch 抓一次。");
        }
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException("读取缓存 event feed 失败: " + p, e);
        }
    }

    private Contest requireContest(Long contestId) {
        return contests.findById(contestId)
                .orElseThrow(() -> ApiException.notFound("比赛不存在"));
    }
}
