package com.contesthelper.controller;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 资料管理 FilesController 回归测试：
 * 1. 子目录文件预览与下载（Spring Boot 3 PathPatternParser {*filePath} 多段路径匹配）
 * 2. CSV/XLSX MIME 类型与 updated_at 字段返回
 * 3. 路径穿越与根目录删除防护
 */
class FilesControllerTest {

    @TempDir
    Path tempDir;

    private FilesController newController() {
        AppProperties props = new AppProperties();
        props.setDataDir(tempDir.toString());
        return new FilesController(props);
    }

    @Test
    @DisplayName("子目录 CSV 文件可通过多段路径与 query 参数正常预览和下载")
    @SuppressWarnings("unchecked")
    void nestedSubfolderPreviewAndDownloadWork() throws Exception {
        FilesController ctrl = newController();
        ctrl.createFolder(Map.of("path", "", "name", "2026报名表"));

        byte[] csvBytes = "队名,学校\n星火队,东华大学\n".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile mp = new MockMultipartFile("file", "校内名单.csv", "text/csv", csvBytes);
        Map<String, Object> uploaded = ctrl.uploadFile(mp, "2026报名表");
        assertEquals("校内名单.csv", uploaded.get("name"));

        List<Map<String, Object>> tree = ctrl.getFileTree();
        assertEquals(1, tree.size());
        assertNotNull(tree.get(0).get("updated_at"));
        List<Map<String, Object>> children = (List<Map<String, Object>>) tree.get(0).get("children");
        assertEquals(1, children.size());
        assertEquals("2026报名表/校内名单.csv", children.get(0).get("path"));

        // 通过 MockMvc 验证 Spring PathPatternParser 对多段路径 {*filePath} 的真实路由分发
        MockMvc mvc = MockMvcBuilders.standaloneSetup(ctrl).build();
        mvc.perform(get("/api/files/preview/2026报名表/校内名单.csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")));

        mvc.perform(get("/api/files/download/2026报名表/校内名单.csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")));

        // 同时兼容 query 参数
        mvc.perform(get("/api/files/download").param("path", "2026报名表/校内名单.csv"))
                .andExpect(status().isOk());

        // 直接调用验证 leading slash 处理
        var resp = ctrl.downloadFile("/2026报名表/校内名单.csv", new MockHttpServletResponse());
        assertEquals(200, resp.getStatusCode().value());
    }

    @Test
    @DisplayName("路径穿越、空字节与删除根目录均被拒绝")
    void securityGuardsRejectTraversalAndNullBytes() {
        FilesController ctrl = newController();
        assertThrows(ApiException.class, () -> ctrl.deleteFile(""));
        assertThrows(ApiException.class, () -> ctrl.deleteFile("."));
        assertThrows(ApiException.class, () -> ctrl.deleteFile("../outside.txt"));
        assertThrows(ApiException.class, () -> ctrl.deleteFile("bad\u0000name.txt"));
        assertThrows(ApiException.class, () -> ctrl.createFolder(Map.of("path", "", "name", "a/b")));
        assertThrows(ApiException.class, () -> ctrl.createFolder(Map.of("path", "", "name", "bad\u0000dir")));
    }
}
