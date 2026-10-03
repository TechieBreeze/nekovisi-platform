package com.contesthelper.dto;

import com.contesthelper.exception.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * PUT /api/contests/{contestId}/export-fields 的请求体。
 *
 * <p>存在的理由：原实现是 {@code @RequestBody List<String> fields} —— 裸集合没有 wrapper，
 * 两条防护都落空：
 * <ul>
 *   <li>没有 @Valid → 元素级约束无处声明；</li>
 *   <li>裸集合直接接收 JSON 数组，body 为字面量 {@code null} 时 Jackson 会把字段置 null，
 *       下一行 {@code new ArrayList<Object>(fields)} 直接 NPE → 兜底 handler → 500。</li>
 * </ul>
 *
 * <p>对照组：同文件 ContestsController 的 updateContestRooms 已正确写成
 * {@code @Valid @RequestBody List<@NotNull Long>}，裸集合在有 @Valid 时是可以的；
 * 但 Jackson 的 body→null 语义裸集合挡不住，wrapper 更安全且能表达"必须有 fields 键"。
 *
 * <p>使用方式（ContestsController:782，另一 agent 负责改）：
 * <pre>{@code
 * @PutMapping("/{contestId}/export-fields")
 * @Transactional
 * public Map<String, Object> updateExportFields(@PathVariable Long contestId,
 *                                                @Valid @RequestBody ExportFieldsUpdateRequest req) {
 *     Contest contest = requireContest(contestId);
 *     contest.setExportFields(req.toEntityFields());
 *     ...
 * }
 * }</pre>
 * 注意 body 形状随之变成 <code>{"fields": [...]}</code>，
 * 前端 {@code updateExportFields} 需从 JSON.stringify(fields) 改成 JSON.stringify({ fields })。
 */
@Data
public class ExportFieldsUpdateRequest {

    @NotNull(message = "fields 不能为 null（若要清空导出字段，请显式传 {\"fields\": []}）")
    @NotEmpty(message = "fields 不能为空数组")
    private List<@NotNull(message = "fields 里不能有 null 元素")
                 @NotBlank(message = "fields 里不能有空字符串元素") String> fields;

    /**
     * 转成实体侧的 {@code List<Object>} 并做**写入侧**元素校验（双保险）。
     *
     * <p>为什么除了 Bean Validation 还要这一层：
     * <ul>
     *   <li>读取侧 {@link ContestResponse#fromContest} 对非标量元素抛 IllegalArgumentException
     *       （现在映射成 400），但那只是"炸在读取侧"——用户看到的是自己的比赛打不开，
     *       而脏数据还躺在库里等着下次 GET 继续 400。真正该拦的是写入侧。</li>
     *   <li>Bean Validation 只在 MVC 层生效；service / 定时任务 / 内部调用直接 new 这个 DTO
     *       会绕过注解，必须在这里兜住。</li>
     * </ul>
     *
     * @throws ApiException 400（fields 为 null / 含 null 或空串元素）
     */
    public List<Object> toEntityFields() {
        if (fields == null) {
            throw ApiException.badRequest("fields 不能为 null（若要清空导出字段，请显式传 {\"fields\": []}）");
        }
        List<Object> out = new ArrayList<>(fields.size());
        for (String f : fields) {
            if (f == null) {
                throw ApiException.badRequest("fields 里不能有 null 元素");
            }
            if (f.isBlank()) {
                throw ApiException.badRequest("fields 里不能有空字符串元素");
            }
            // 只接受标量。元素类型已是 String，这里再挡一次数组/MultipartFile 之类的意外注入，
            // 保证写进 jsonb 列的永远是标量数组（读取侧 ContestResponse 依赖这个不变量）。
            out.add(f);
        }
        return out;
    }
}
