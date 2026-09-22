package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 工具注册表 — 对应 services/tool_registry.py。
 * 扫描 data/tools/ 下的 manifest.json，执行时通过 python3 子进程调用插件 handler.py 的 run()。
 */
@Service
public class ToolRegistry {

    private final AppProperties props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Map<String, Object>> tools = new LinkedHashMap<>();
    private Path runnerScript;

    public ToolRegistry(AppProperties props) {
        this.props = props;
    }

    @PostConstruct
    public void init() throws IOException {
        // 写入 python runner 脚本（用于在子进程中执行插件 handler.run()）
        Path tmp = Files.createTempFile("contesthelper_tool_runner", ".py");
        Files.writeString(tmp, RUNNER, StandardCharsets.UTF_8);
        tmp.toFile().deleteOnExit();
        this.runnerScript = tmp;
        scan();
    }

    /** 扫描 data/tools/ 目录，加载所有有效 manifest.json — 对应 scan() */
    public synchronized void scan() {
        tools.clear();
        Path toolsDir = props.toolsDir();
        File[] dirs = toolsDir.toFile().listFiles(File::isDirectory);
        if (dirs == null) {
            return;
        }
        java.util.Arrays.sort(dirs, java.util.Comparator.comparing(File::getName));
        for (File toolDir : dirs) {
            Path manifestPath = toolDir.toPath().resolve("manifest.json");
            if (!Files.exists(manifestPath)) {
                continue;
            }
            try {
                String json = Files.readString(manifestPath, StandardCharsets.UTF_8);
                @SuppressWarnings("unchecked")
                Map<String, Object> manifest = mapper.readValue(json, Map.class);
                String id = String.valueOf(manifest.get("id"));
                if (id == null || id.isBlank() || "null".equals(id)) {
                    continue;
                }
                // 规范化 input 字段：补齐所有声明键（缺失置 null），与 Python Pydantic 序列化行为对齐
                normalizeInputs(manifest);
                tools.put(id, manifest);
            } catch (Exception e) {
                System.err.println("[ToolRegistry] 跳过无效工具 " + toolDir.getName() + ": " + e.getMessage());
            }
        }
    }

    /**
     * 规范化 manifest 的 inputs：为每个 input 补齐前端 ManifestInput 声明的全部键
     * （缺失置 null），使响应与 Python Pydantic 序列化所有声明字段的行为一致。
     */
    @SuppressWarnings("unchecked")
    private void normalizeInputs(Map<String, Object> manifest) {
        Object inputs = manifest.get("inputs");
        if (!(inputs instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> input = new LinkedHashMap<>();
            input.putAll((Map<String, Object>) raw);
            for (String key : INPUT_FIELD_KEYS) {
                input.putIfAbsent(key, null);
            }
            // 用规范化后的 map 替换原位置
            int idx = ((List<Object>) list).indexOf(item);
            if (idx >= 0) {
                ((List<Object>) list).set(idx, input);
            }
        }
        // 输出字段补齐 filename（Python ManifestOutput 声明的可选键）
        Object outputs = manifest.get("outputs");
        if (outputs instanceof List<?> outList) {
            for (Object item : outList) {
                if (item instanceof Map<?, ?> raw) {
                    Map<String, Object> output = new LinkedHashMap<>((Map<String, Object>) raw);
                    output.putIfAbsent("filename", null);
                    int idx = ((List<Object>) outList).indexOf(item);
                    if (idx >= 0) {
                        ((List<Object>) outList).set(idx, output);
                    }
                }
            }
        }
    }

    /** 前端 ManifestInput 声明的完整字段集（含可选字段） */
    private static final List<String> INPUT_FIELD_KEYS = List.of(
            "name", "type", "label", "required", "default",
            "placeholder", "description", "min", "max", "options", "accept", "rows");

    public List<Map<String, Object>> getAll() {
        return new ArrayList<>(tools.values());
    }

    public Map<String, Object> get(String toolId) {
        return tools.get(toolId);
    }

    /** 执行工具 handler.run()，带 30 秒超时 — 对应 execute() */
    public Map<String, Object> execute(String toolId, Map<String, Object> params) {
        if (!tools.containsKey(toolId)) {
            return error("工具 '" + toolId + "' 未注册");
        }
        Path toolsDir = props.toolsDir();
        // 先 toAbsolutePath 再 normalize，确保相对数据目录下的 ".." 被正确消解
        Path handlerPath = toolsDir.resolve(toolId).resolve("handler.py").toAbsolutePath().normalize();
        // 路径安全
        if (toolId.contains("..") || !handlerPath.startsWith(toolsDir.toAbsolutePath().normalize())) {
            return error("非法工具 ID: " + toolId);
        }
        if (!Files.exists(handlerPath)) {
            return error("handler.py 不存在: " + handlerPath);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("python3", runnerScript.toString(), toolId, handlerPath.toString());
            pb.directory(toolsDir.toFile());
            Process process = pb.start();
            // 写 params 到 stdin
            try (var stdin = process.getOutputStream()) {
                stdin.write(mapper.writeValueAsBytes(params));
            }
            boolean finished = process.waitFor(30, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return error("执行超时（30秒）");
            }
            String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                return error("执行失败: " + (stderr.isBlank() ? stdout : stderr).trim());
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> result = mapper.readValue(stdout, Map.class);
            return result;
        } catch (Exception e) {
            return error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private Map<String, Object> error(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", false);
        m.put("error", msg);
        m.put("outputs", List.of());
        return m;
    }

    private static final String RUNNER = """
import sys, json, importlib.util
tool_id = sys.argv[1]
handler_path = sys.argv[2]
params = json.loads(sys.stdin.read())
spec = importlib.util.spec_from_file_location("tool_handler_" + tool_id, handler_path)
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
run_fn = getattr(mod, "run", None)
if run_fn is None:
    print(json.dumps({"success": False, "error": "handler.py 缺少 run() 函数", "outputs": []}))
else:
    result = run_fn(params)
    print(json.dumps(result, ensure_ascii=False))
""";
}
