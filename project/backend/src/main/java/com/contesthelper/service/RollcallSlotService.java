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
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 滚榜快照槽位服务 —— 4 个全局共享的缓存区。
 *
 * <p><b>为什么用文件而不是数据库表</b>：槽位里存的是「某场比赛某个时刻的完整
 * 滚榜数据」，体积大（20 队 × 13 题 + 全部提交）、只整体读写、从不被单条查询。
 * 文件 + 原子重命名天然满足，且可以直接被 dump 出来做现场备份。
 *
 * <p><b>槽位语义</b>：
 * <ul>
 *   <li>全局只有 4 个，任意比赛都能写进任意槽位</li>
 *   <li>元数据强制带 contestId / contestName —— 防止拿错比赛的数据去滚榜</li>
 *   <li>覆盖已有槽位<b>必须显式 overwrite=true</b>，否则 409</li>
 * </ul>
 */
@Service
public class RollcallSlotService {

    /** 槽位总数 —— 与前端设置页的 4 个下拉项对应 */
    public static final int SLOT_COUNT = 4;

    private static final String DATA_FILE = "data.json";
    private static final String META_FILE = "meta.json";
    private static final DateTimeFormatter TS = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final AppProperties props;
    private final ObjectMapper mapper;

    public RollcallSlotService(AppProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    /**
     * 槽位元数据 —— 存 data.json 旁边，读槽位列表时不必加载大文件。
     *
     * <p><b>JSON 字段是 snake_case</b>（{@code contest_id}）：平台在
     * application.yml 里全局配了 {@code property-naming-strategy: SNAKE_CASE}，
     * 所有 record / DTO 都遵循。前端类型定义（src/api/rollcall.ts）已按此对齐。
     */
    public record SlotMeta(int slot, boolean occupied, Long contestId, String contestName,
                           String savedAt, int teamCount, int problemCount,
                           int pendingCount, boolean freezeEnabled) {
        public static SlotMeta empty(int slot) {
            return new SlotMeta(slot, false, null, null, null, 0, 0, 0, false);
        }
    }

    /** 读一个槽位的完整数据（含 meta）。 */
    public record SlotContent(SlotMeta meta, Map<String, Object> data) {
    }

    private Path slotDir(int slot) {
        return props.dataDirPath().resolve("rollcall-slots");
    }

    private Path dataPath(int slot) {
        return slotDir(slot).resolve("slot-" + slot).resolve(DATA_FILE);
    }

    private Path snapshotPath(int slot) {
        return slotDir(slot).resolve("slot-" + slot).resolve("snapshot.json");
    }

    private Path metaPath(int slot) {
        return slotDir(slot).resolve("slot-" + slot).resolve(META_FILE);
    }

    private void validateSlot(int slot) {
        if (slot < 1 || slot > SLOT_COUNT) {
            throw ApiException.badRequest("槽位编号必须在 1.." + SLOT_COUNT + " 之间，收到 " + slot);
        }
    }

    // ==================== 读 ====================

    /** 列出全部 4 个槽位（含未占用的空槽）。 */
    public synchronized List<SlotMeta> listSlots() {
        List<SlotMeta> out = new ArrayList<>(SLOT_COUNT);
        for (int i = 1; i <= SLOT_COUNT; i++) {
            out.add(readMeta(i));
        }
        return out;
    }

    public synchronized SlotMeta readMeta(int slot) {
        validateSlot(slot);
        if (Files.exists(snapshotPath(slot))) return readSlot(slot).meta();
        Path p = metaPath(slot);
        if (!Files.exists(p)) {
            return SlotMeta.empty(slot);
        }
        try {
            return mapper.readValue(Files.readString(p, StandardCharsets.UTF_8), SlotMeta.class);
        } catch (Exception e) {
            return SlotMeta.empty(slot);
        }
    }

    /** Read an atomic snapshot, falling back to legacy data.json/meta.json for existing slots. */
    public synchronized SlotContent readSlot(int slot) {
        validateSlot(slot);
        Path snapshot = snapshotPath(slot);
        if (Files.exists(snapshot)) {
            try {
                SlotContent content = mapper.readValue(Files.readString(snapshot, StandardCharsets.UTF_8), SlotContent.class);
                if (content.meta() == null || !content.meta().occupied() || content.meta().slot() != slot || content.data() == null) {
                    throw new IOException("槽位元数据与内容不一致");
                }
                return content;
            } catch (IOException e) { throw new IllegalStateException("槽位 " + slot + " 损坏，请重新生成", e); }
        }
        Path dp = dataPath(slot);
        if (!Files.exists(dp)) {
            throw ApiException.notFound("槽位 " + slot + " 是空的");
        }
        try {
            Map<String, Object> data = mapper.readValue(
                    Files.readString(dp, StandardCharsets.UTF_8), new TypeReference<>() { });
            return new SlotContent(readMeta(slot), data);
        } catch (IOException e) {
            throw new RuntimeException("读取槽位 " + slot + " 失败: " + dp, e);
        }
    }

    // ==================== 写 ====================

    /**
     * 把某场比赛的滚榜数据存入指定槽位。
     *
     * @param overwrite 槽位已被占用时是否覆盖。<b>默认 false</b> —— 现场换比赛时
     *                  误覆盖会丢掉刚存好的快照，必须显式确认。
     * @throws ApiException 槽位已占用且未指定 overwrite（409）
     */
    public synchronized SlotMeta writeSlot(int slot, Long contestId, String contestName,
                              Map<String, Object> data, boolean overwrite,
                              boolean freezeEnabled, int pendingCount) {
        validateSlot(slot);
        SlotMeta existing = readMeta(slot);
        if (existing.occupied() && !overwrite) {
            throw new ApiException(409, "槽位 " + slot + " 已被「" + existing.contestName()
                    + "」占用。如需覆盖请传 overwrite=true（会丢失原快照）。");
        }

        int teamCount = 0, problemCount = 0;
        if (data.get("teams") instanceof List<?> l) {
            teamCount = l.size();
        }
        if (data.get("problems") instanceof List<?> l) {
            problemCount = l.size();
        }

        SlotMeta meta = new SlotMeta(slot, true, contestId, contestName,
                OffsetDateTime.now(ZoneOffset.ofHours(8))
                        .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).format(TS),
                teamCount, problemCount, pendingCount, freezeEnabled);

        Path dir = slotDir(slot).resolve("slot-" + slot);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new RuntimeException("创建槽位目录失败: " + dir, e);
        }
        try {
            // One generation is one file, so a crash cannot combine new data with old metadata.
            String snapshotJson = mapper.writeValueAsString(new SlotContent(meta, data));
            atomicWrite(snapshotPath(slot), snapshotJson);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new RuntimeException("序列化槽位数据失败", e);
        }
        return meta;
    }

    /** 清空一个槽位。 */
    public synchronized void clearSlot(int slot) {
        validateSlot(slot);
        Path dir = slotDir(slot).resolve("slot-" + slot);
        try {
            if (Files.isDirectory(dir)) {
                try (var s = Files.list(dir)) {
                    s.forEach(f -> {
                        try {
                            Files.deleteIfExists(f);
                        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                    });
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("清空槽位 " + slot + " 失败", e);
        }
    }

    // ==================== 工具 ====================

    private void atomicWrite(Path target, String content) {
        Path tmp;
        try { tmp = Files.createTempFile(target.getParent(), "slot-", ".tmp"); }
        catch (IOException e) { throw new IllegalStateException("无法创建槽位临时文件", e); }
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new RuntimeException("写入失败: " + target, e);
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 清理失败可忽略
            }
        }
    }
}
