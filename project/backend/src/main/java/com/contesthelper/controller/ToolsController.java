package com.contesthelper.controller;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.contesthelper.service.ToolRegistry;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 工具 API — 对应 routers/tools.py。
 */
@RestController
@RequestMapping("/api/tools")
public class ToolsController {

    private final ToolRegistry toolRegistry;
    private final AppProperties props;

    public ToolsController(ToolRegistry toolRegistry, AppProperties props) {
        this.toolRegistry = toolRegistry;
        this.props = props;
    }

    @GetMapping("")
    public List<Map<String, Object>> listTools() {
        return toolRegistry.getAll();
    }

    @GetMapping("/{toolId}")
    public Map<String, Object> getTool(@PathVariable String toolId) {
        Map<String, Object> tool = toolRegistry.get(toolId);
        if (tool == null) {
            throw ApiException.notFound("工具 '" + toolId + "' 不存在");
        }
        return tool;
    }

    @PostMapping("/{toolId}/execute")
    public Map<String, Object> executeTool(@PathVariable String toolId, @RequestBody Map<String, Object> params) {
        if (toolRegistry.get(toolId) == null) {
            throw ApiException.notFound("工具 '" + toolId + "' 不存在");
        }
        return toolRegistry.execute(toolId, params);
    }

    @GetMapping("/{toolId}/page")
    public ResponseEntity<Resource> getToolPage(@PathVariable String toolId) {
        if (toolId.contains("..")) {
            throw ApiException.badRequest("非法工具 ID");
        }
        Path toolsDir = props.toolsDir();
        Path pageFile = toolsDir.resolve(toolId).resolve("page.js").normalize().toAbsolutePath();
        if (!Files.exists(pageFile) || !pageFile.startsWith(toolsDir.toAbsolutePath().normalize())) {
            throw ApiException.notFound("该工具没有自定义页面");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/javascript"))
                .body(new FileSystemResource(pageFile));
    }
}
