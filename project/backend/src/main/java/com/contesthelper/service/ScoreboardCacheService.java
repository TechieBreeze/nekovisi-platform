package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 榜单快照缓存服务 — draft / last-good 分离。
 *
 * 只持久化真实 OJ 拉取数据；Mock 数据由调用方在内存中处理，不进入此服务。
 * 对应 Python services/scoreboard_cache.py。
 *
 * 注意：Python 的 get_cache_dir 以 get_app_root() 为根，Java 侧以 AppProperties.dataDirPath()
 * （对应 Python get_data_dir()）为根；最终缓存路径均为 &lt;root&gt;/&lt;contest_id&gt;/resolver/。
 */
@Service
public class ScoreboardCacheService {

    public static final String DRAFT_SCOREBOARD = "draft-scoreboard.json";
    public static final String DRAFT_EVENT_FEED = "draft-event-feed.ndjson";
    public static final String LAST_GOOD_SCOREBOARD = "last-good-scoreboard.json";
    public static final String LAST_GOOD_EVENT_FEED = "last-good-event-feed.ndjson";
    public static final String RESOLVER_EVENT_FEED = "event-feed.ndjson";
    public static final String META_FILE = "scoreboard-cache-meta.json";

    /** created_at 格式：对应 Python datetime.now().astimezone().isoformat(timespec="seconds") */
    private static final DateTimeFormatter CREATED_AT_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final AppProperties props;
    private final ObjectMapper mapper;

    public ScoreboardCacheService(AppProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    /** 缓存条目元数据 — 对应 CacheEntryMeta dataclass */
    public record CacheEntryMeta(String source, String createdAt, int teamCount, int problemCount,
                                 List<String> warnings) {
        // Python 默认值: source="oj", created_at="", team_count=0, problem_count=0, warnings=[]
        public CacheEntryMeta {
            source = source == null ? "oj" : source;
            createdAt = createdAt == null ? "" : createdAt;
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** 对应 to_dict() */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", source);
            m.put("created_at", createdAt);
            m.put("team_count", teamCount);
            m.put("problem_count", problemCount);
            m.put("warnings", warnings);
            return m;
        }
    }

    /** 获取比赛快照缓存目录 — 对应 get_cache_dir */
    public Path getCacheDir(Long contestId) {
        Path d = props.dataDirPath().resolve(String.valueOf(contestId)).resolve("resolver");
        try {
            Files.createDirectories(d);
        } catch (IOException e) {
            throw new RuntimeException("创建缓存目录失败: " + d, e);
        }
        return d;
    }

    /** meta 文件路径 — 对应 _meta_path */
    private Path metaPath(Long contestId) {
        return getCacheDir(contestId).resolve(META_FILE);
    }

    /** 读取 meta — 对应 _read_meta（文件缺失或损坏时返回空结构） */
    private Map<String, Object> readMeta(Long contestId) {
        Path p = metaPath(contestId);
        if (!Files.exists(p)) {
            return emptyMeta();
        }
        try {
            return mapper.readValue(Files.readString(p, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() { });
        } catch (Exception e) {
            return emptyMeta();
        }
    }

    /** 写入 meta — 对应 _write_meta */
    private void writeMeta(Long contestId, Map<String, Object> meta) {
        try {
            atomicWriteText(metaPath(contestId),
                    mapper.writerWithDefaultPrettyPrinter().writeValueAsString(meta));
        } catch (IOException e) {
            throw new RuntimeException("写入缓存 meta 失败", e);
        }
    }

    /** 空 meta 结构 — 对应 {"draft": None, "last_good": None} */
    private static Map<String, Object> emptyMeta() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("draft", null);
        m.put("last_good", null);
        return m;
    }

    /**
     * 把文本写入 target 同目录下的临时文件，再原子重命名 — 对应 _atomic_write_text。
     */
    private void atomicWriteText(Path target, String content) {
        try {
            Files.createDirectories(target.getParent());
        } catch (IOException e) {
            throw new RuntimeException("创建目录失败: " + target.getParent(), e);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new RuntimeException("写入文件失败: " + target, e);
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 清理失败可忽略
            }
        }
    }

    /** 各缓存文件路径 — 对应 _scoreboard_paths */
    private Map<String, Path> scoreboardPaths(Long contestId) {
        Path d = getCacheDir(contestId);
        Map<String, Path> paths = new LinkedHashMap<>();
        paths.put(DRAFT_SCOREBOARD, d.resolve(DRAFT_SCOREBOARD));
        paths.put(DRAFT_EVENT_FEED, d.resolve(DRAFT_EVENT_FEED));
        paths.put(LAST_GOOD_SCOREBOARD, d.resolve(LAST_GOOD_SCOREBOARD));
        paths.put(LAST_GOOD_EVENT_FEED, d.resolve(LAST_GOOD_EVENT_FEED));
        paths.put(RESOLVER_EVENT_FEED, d.resolve(RESOLVER_EVENT_FEED));
        return paths;
    }

    /** 构建缓存条目 meta — 对应 _build_meta */
    private CacheEntryMeta buildMeta(Map<String, Object> scoreboard, List<String> warnings) {
        return new CacheEntryMeta(
                "oj",
                OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(CREATED_AT_FORMAT),
                scoreboard.get("rows") instanceof List<?> l ? l.size() : 0,
                scoreboard.get("problems") instanceof List<?> l ? l.size() : 0,
                warnings == null ? List.of() : new ArrayList<>(warnings));
    }

    /** 保存新拉取的真实榜单为 draft；同时更新 meta — 对应 save_draft */
    public Map<String, Object> saveDraft(Long contestId, Map<String, Object> scoreboard, String eventFeedContent) {
        return saveDraft(contestId, scoreboard, eventFeedContent, null);
    }

    /** 保存新拉取的真实榜单为 draft；同时更新 meta — 对应 save_draft */
    public Map<String, Object> saveDraft(Long contestId, Map<String, Object> scoreboard, String eventFeedContent,
                                         List<String> warnings) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        try {
            atomicWriteText(paths.get(DRAFT_SCOREBOARD),
                    mapper.writerWithDefaultPrettyPrinter().writeValueAsString(scoreboard));
        } catch (IOException e) {
            throw new RuntimeException("序列化 scoreboard 失败", e);
        }
        atomicWriteText(paths.get(DRAFT_EVENT_FEED), eventFeedContent);
        Map<String, Object> meta = readMeta(contestId);
        meta.put("draft", buildMeta(scoreboard, warnings).toMap());
        writeMeta(contestId, meta);
        // 对应 Python: {**(meta["draft"] or {}), "source": "draft"}
        Map<String, Object> result = new LinkedHashMap<>();
        if (meta.get("draft") instanceof Map<?, ?> dm) {
            for (Map.Entry<?, ?> e : dm.entrySet()) {
                result.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        result.put("source", "draft");
        return result;
    }

    /**
     * 读取 draft 或 last-good scoreboard — 对应 load_scoreboard。
     *
     * @param source "draft" 或 "last_good"
     */
    public Map<String, Object> loadScoreboard(Long contestId, String source) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        String fname = "draft".equals(source) ? DRAFT_SCOREBOARD : LAST_GOOD_SCOREBOARD;
        Path p = paths.get(fname);
        if (!Files.exists(p)) {
            // 对应 Python FileNotFoundError
            throw ApiException.notFound("No cached scoreboard for source=" + source);
        }
        try {
            return mapper.readValue(Files.readString(p, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() { });
        } catch (IOException e) {
            throw new RuntimeException("读取缓存 scoreboard 失败: " + p, e);
        }
    }

    /** 读取缓存状态 — 对应 load_cache_status */
    public Map<String, Object> loadCacheStatus(Long contestId) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        Map<String, Object> meta = readMeta(contestId);
        boolean hasDraft = Files.exists(paths.get(DRAFT_SCOREBOARD));
        boolean hasLastGood = Files.exists(paths.get(LAST_GOOD_SCOREBOARD));
        String currentDefault;
        if (hasLastGood) {
            currentDefault = "last_good";
        } else if (hasDraft) {
            currentDefault = "draft";
        } else {
            currentDefault = "none";
        }

        Map<String, Object> scoreboard = null;
        if ("last_good".equals(currentDefault)) {
            try {
                scoreboard = loadScoreboard(contestId, "last_good");
            } catch (ApiException e) {
                scoreboard = null;
            }
        } else if ("draft".equals(currentDefault)) {
            try {
                scoreboard = loadScoreboard(contestId, "draft");
            } catch (ApiException e) {
                scoreboard = null;
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("has_draft", hasDraft);
        result.put("has_last_good", hasLastGood);
        result.put("current_default", currentDefault);
        result.put("draft", meta.get("draft"));
        result.put("last_good", meta.get("last_good"));
        result.put("scoreboard", scoreboard);
        return result;
    }

    /**
     * 把 draft 或 last-good event feed 复制为 Resolver 启动用的 event-feed.ndjson — 对应 prepare_event_feed_for_resolver。
     *
     * @param source "draft" 或 "last_good"
     */
    public Path prepareEventFeedForResolver(Long contestId, String source) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        String srcName = "draft".equals(source) ? DRAFT_EVENT_FEED : LAST_GOOD_EVENT_FEED;
        Path src = paths.get(srcName);
        if (!Files.exists(src)) {
            // 对应 Python FileNotFoundError
            throw ApiException.notFound("No cached event feed for source=" + source);
        }
        Path target = paths.get(RESOLVER_EVENT_FEED);
        // 目标文件可能正被 Resolver 读取；写到临时文件再原子替换
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new RuntimeException("准备 resolver event feed 失败", e);
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 清理失败可忽略
            }
        }
        return target;
    }

    /** 晋升 draft 为 last-good。仅在 draft 存在时执行 — 对应 promote_draft_to_last_good */
    public Map<String, Object> promoteDraftToLastGood(Long contestId) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        if (!Files.exists(paths.get(DRAFT_SCOREBOARD)) || !Files.exists(paths.get(DRAFT_EVENT_FEED))) {
            // 对应 Python FileNotFoundError
            throw ApiException.notFound("No draft to promote");
        }
        try {
            Files.copy(paths.get(DRAFT_SCOREBOARD), paths.get(LAST_GOOD_SCOREBOARD),
                    StandardCopyOption.REPLACE_EXISTING);
            Files.copy(paths.get(DRAFT_EVENT_FEED), paths.get(LAST_GOOD_EVENT_FEED),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new RuntimeException("晋升 draft 为 last-good 失败", e);
        }
        Map<String, Object> meta = readMeta(contestId);
        meta.put("last_good", meta.get("draft"));
        writeMeta(contestId, meta);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("promoted", true);
        result.put("last_good", meta.get("last_good"));
        return result;
    }

    /** 恢复 last-good 快照，返回 scoreboard 数据 — 对应 restore_last_good_scoreboard */
    public Map<String, Object> restoreLastGoodScoreboard(Long contestId) {
        Map<String, Path> paths = scoreboardPaths(contestId);
        if (!Files.exists(paths.get(LAST_GOOD_SCOREBOARD))) {
            // 对应 Python FileNotFoundError
            throw ApiException.notFound("No last-good snapshot to restore");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("has_last_good", true);
        result.put("scoreboard", loadScoreboard(contestId, "last_good"));
        return result;
    }
}
