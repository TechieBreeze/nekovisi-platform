package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.*;

/** Immutable local evidence, committed before the first destructive OJ operation. */
@Service
public class ContestArchiveService {
    private final ContestRepository contests;
    private final RegistrationFormRepository forms;
    private final RegistrationRepository registrations;
    private final ContestAccountRepository accounts;
    private final SeatAssignmentRepository assignments;
    private final ContestRoomRepository contestRooms;
    private final RoomRepository rooms;
    private final SeatRepository seats;
    private final GroupRoomMappingRepository groups;
    private final ScoreboardService scoreboard;
    private final EventFeedService feeds;
    private final RollcallDataAssembler assembler;
    private final AppProperties props;
    private final ObjectMapper mapper;

    public ContestArchiveService(ContestRepository contests, RegistrationFormRepository forms,
            RegistrationRepository registrations, ContestAccountRepository accounts,
            SeatAssignmentRepository assignments, ContestRoomRepository contestRooms,
            RoomRepository rooms, SeatRepository seats, GroupRoomMappingRepository groups,
            ScoreboardService scoreboard, EventFeedService feeds, RollcallDataAssembler assembler,
            AppProperties props, ObjectMapper mapper) {
        this.contests = contests;
        this.forms = forms;
        this.registrations = registrations;
        this.accounts = accounts;
        this.assignments = assignments;
        this.contestRooms = contestRooms;
        this.rooms = rooms;
        this.seats = seats;
        this.groups = groups;
        this.scoreboard = scoreboard;
        this.feeds = feeds;
        this.assembler = assembler;
        this.props = props;
        this.mapper = mapper;
    }

    private Path path(Long id) {
        return props.dataDirPath().resolve(String.valueOf(id)).resolve("archive").resolve("final.json");
    }

    public synchronized void ensureArchive(Long id) {
        Contest contest = contests.findById(id).orElseThrow(() -> ApiException.notFound("比赛不存在"));
        if (!List.of("finished", "archiving").contains(contest.getStatus())) throw ApiException.conflict("只能为已结束的比赛保存归档");
        if (Files.exists(path(id))) {
            Map<String, Object> archived = read(id);
            if (!Objects.equals(archived.get("policy_key"), policyKey(contest))) {
                throw ApiException.conflict("比赛参数已不同于先前保存的档案；请先核对档案与 OJ，不可覆盖历史后继续清理");
            }
            return; // Retry after partial deletion must work without contacting a deleted OJ contest.
        }
        Map<String, Object> archive = new LinkedHashMap<>();
        archive.put("version", 1);
        archive.put("contest_id", id);
        archive.put("saved_at", OffsetDateTime.now().toString());
        archive.put("policy_key", policyKey(contest));
        archive.put("contest", contest);
        archive.put("form", forms.findById(contest.getFormId()).orElse(null));
        archive.put("registrations", registrations.findByFormIdOrderByIdAsc(contest.getFormId()));
        List<ContestAccount> accountSnapshot = accounts.findByContestId(id);
        if (contest.getOjContestId() == null && accountSnapshot.stream().anyMatch(a -> "pushed".equals(a.getPushStatus()))) {
            throw ApiException.conflict("存在已推送的账号但缺少正赛 OJ ID，不能用名单档案替代赛果，请恢复比赛关联");
        }
        archive.put("accounts", accountSnapshot);
        List<SeatAssignment> seating = assignments.findByContestId(id);
        archive.put("assignments", seating);
        List<Long> roomIds = contestRooms.findByContestId(id).stream().map(ContestRoom::getRoomId).toList();
        archive.put("rooms", rooms.findAllById(roomIds));
        List<Seat> seatSnapshot = new ArrayList<>();
        for (Long roomId : roomIds) seatSnapshot.addAll(seats.findByRoomIdOrderByYAscXAsc(roomId));
        archive.put("seats", seatSnapshot);
        archive.put("group_mappings", groups.findByContestId(id));
        if (contest.getOjContestId() != null) {
            var raw = scoreboard.fetchScoreboardFromOj(id, false);
            Map<String, Object> rendered = feeds.renderEventFeed(id, raw);
            if (!Boolean.TRUE.equals(rendered.get("finalized_snapshot"))) {
                throw ApiException.conflict("OJ 尚未审定终榜，不能归档清理；请先在 OJ 完成比赛审定");
            }
            String content = String.valueOf(rendered.get("content"));
            var built = RollcallSnapshotBuilder.assemble(assembler, scoreboard, content, contest);
            verifyTerminalScores(raw, built.data());
            archive.put("scoreboard", scoreboard.buildScoreboardData(id, false, raw));
            archive.put("event_feed", content);
            archive.put("rollcall", built.data());
            archive.put("freeze_enabled", built.freezeEnabled());
            archive.put("warnings", built.warnings());
        } else if (contest.getOjWarmupId() != null) {
            throw ApiException.conflict("只有热身赛关联而没有正赛数据，请先补齐赛果档案再归档");
        }
        write(id, archive);
        read(id); // Read-back and hash verification must complete before cleanup may proceed.
    }

    @SuppressWarnings("unchecked")
    private void verifyTerminalScores(OjScoreboardBase.RawScoreboardData raw, Map<String, Object> data) {
        Map<String, Object> finals = (Map<String, Object>) data.get("finalResults");
        for (var row : raw.rows()) {
            Map<String, Object> cells = (Map<String, Object>) finals.get(row.teamId());
            if (cells == null) throw ApiException.conflict("终榜队伍与事件流不一致");
            int solved = 0;
            long penalty = 0;
            for (Object cell : cells.values()) {
                if (cell instanceof Map<?, ?> value && "SOLVED".equals(value.get("status"))) {
                    solved++;
                    penalty += ((Number) value.get("penalty")).longValue();
                }
            }
            if (solved != row.numSolved() || penalty != row.totalTime()) {
                throw ApiException.conflict("事件流重算结果与 OJ 终榜不一致：" + row.teamId() + "；已停止清理");
            }
        }
    }

    private String policyKey(Contest c) {
        try {
            Map<String, Object> key = new TreeMap<>();
            key.put("id", c.getId()); key.put("prefix", c.getPrefix()); key.put("form", c.getFormId());
            key.put("oj", c.getOjConfigId()); key.put("start", c.getStartTime()); key.put("duration", c.getDuration());
            key.put("freeze", c.getFreezeDuration()); key.put("penalty", c.getPenaltyTime()); key.put("medals", c.getMedalConfig());
            return hash(mapper.copy().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).writeValueAsBytes(key));
        } catch (Exception e) { throw new IllegalStateException("无法计算档案版本", e); }
    }

    private void write(Long id, Map<String, Object> payload) {
        Path target = path(id), temp = null;
        try {
            Files.createDirectories(target.getParent());
            String json = mapper.writeValueAsString(payload);
            String envelope = mapper.writeValueAsString(Map.of("json", json, "sha256", hash(json.getBytes(StandardCharsets.UTF_8))));
            temp = Files.createTempFile(target.getParent(), "archive-", ".tmp");
            Files.writeString(temp, envelope, StandardCharsets.UTF_8);
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target); }
        } catch (Exception e) { throw new IllegalStateException("比赛档案保存失败，未执行远端清理", e); }
        finally { if (temp != null) try { Files.deleteIfExists(temp); } catch (Exception ignored) {} }
    }

    public Map<String, Object> read(Long id) {
        if (!Files.exists(path(id))) throw ApiException.notFound("尚未保存比赛档案");
        try {
            Map<String, String> envelope = mapper.readValue(Files.readString(path(id)), new TypeReference<>() {});
            String json = envelope.get("json");
            if (json == null || !hash(json.getBytes(StandardCharsets.UTF_8)).equals(envelope.get("sha256"))) {
                throw new IllegalStateException("档案校验失败");
            }
            Map<String, Object> payload = mapper.readValue(json, new TypeReference<>() {});
            if (!id.toString().equals(String.valueOf(payload.get("contest_id")))) throw new IllegalStateException("档案比赛不匹配");
            return payload;
        } catch (Exception e) { throw new IllegalStateException("比赛档案损坏，禁止继续清理", e); }
    }

    private static String hash(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}
