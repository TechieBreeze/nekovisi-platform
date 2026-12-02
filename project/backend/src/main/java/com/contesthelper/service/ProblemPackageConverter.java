package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 题目压缩包解析与 OJ 格式自动转换器。
 *
 * <p>以 Codeforces Polygon 标准题包（含 {@code problem.xml}）作为标准参考格式，
 * 同时也原生兼容已经是 DOMjudge / ICPC Problem Package 格式（含 {@code problem.yaml} 或 {@code domjudge-problem.ini}）的压缩包。
 * 上传或编辑元数据后可自动转换为目标 OJ（当前为 DOMjudge ICPC 格式）可直接导入的 ZIP 压缩包。
 */
@Service
public class ProblemPackageConverter {

    /** 防止 ZIP 炸弹：单个题包解压后总字节上限 512MB */
    private static final long MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_ENTRIES = 10_000;

    private static final Map<String, String> FLOAT_CHECKER_FLAGS = Map.of(
            "rcmp4", "float_tolerance 1e-4",
            "rcmp6", "float_tolerance 1e-6",
            "rcmp9", "float_tolerance 1e-9",
            "rcmp", "float_tolerance 1e-6",
            "uncmp", "float_tolerance 1e-6"
    );

    private static final Set<String> DEFAULT_STANDARD_CHECKERS = Set.of(
            "wcmp", "ncmp", "lcmp", "hcmp", "yesno", "nyesno", "acmp", "icmp", "dcmp", "casencmp", "casewcmp", "fcmp"
    );

    /** DOMjudge 默认 compare.cc 大小写不敏感，Polygon 的 wcmp/lcmp/casewcmp 需要显式开启 case_sensitive */
    private static final Set<String> CASE_SENSITIVE_STD_CHECKERS = Set.of(
            "wcmp", "lcmp", "casewcmp"
    );

    public record ConvertOptions(
            String targetOjType,
            String label,
            String titleOverride,
            String color,
            Integer timeLimitMsOverride,
            Integer memoryLimitMbOverride
    ) {}

    public record ConversionResult(
            String detectedFormat,      // "polygon" | "domjudge"
            String targetFormat,        // "domjudge"
            String shortName,
            String title,
            int timeLimitMs,
            int memoryLimitMb,
            int sampleCount,
            int secretCount,
            String checkerType,         // "default" | "float_tolerance" | "custom_testlib" | "custom_interactive"
            boolean interactive,
            boolean hasStatementPdf,
            byte[] statementPdfBytes,
            byte[] convertedZipBytes,
            List<String> warnings
    ) {}

    /** 读取源压缩包并按目标 OJ 格式自动转换。 */
    public ConversionResult parseAndConvert(Path sourceZipPath, ConvertOptions options) {
        try {
            return parseAndConvert(Files.readAllBytes(sourceZipPath), options);
        } catch (IOException e) {
            throw ApiException.badRequest("读取题包文件失败: " + e.getMessage());
        }
    }

    /** 读取源压缩包字节并按目标 OJ 格式自动转换。 */
    public ConversionResult parseAndConvert(byte[] sourceZipBytes, ConvertOptions options) {
        if (sourceZipBytes == null || sourceZipBytes.length == 0) {
            throw ApiException.badRequest("题包文件内容为空");
        }
        String targetOj = (options == null || options.targetOjType() == null || options.targetOjType().isBlank())
                ? "domjudge"
                : options.targetOjType().trim().toLowerCase(Locale.ROOT);
        if (!"domjudge".equals(targetOj)) {
            throw ApiException.badRequest("暂不支持自动转换为 OJ 格式: " + targetOj + "（当前支持: domjudge）");
        }

        Map<String, byte[]> entries = readZipEntries(sourceZipBytes);
        if (entries.isEmpty()) {
            throw ApiException.badRequest("压缩包为空，未包含任何文件");
        }

        if (entries.containsKey("problem.xml")) {
            return convertPolygonToDomjudge(entries, options);
        }
        if (entries.containsKey("problem.yaml") || entries.containsKey("domjudge-problem.ini")) {
            return normalizeDomjudgePackage(entries, options);
        }
        throw ApiException.badRequest(
                "无法识别题包格式：压缩包根目录未找到 Polygon 的 problem.xml，也未找到 DOMjudge/ICPC 的 problem.yaml 或 domjudge-problem.ini");
    }

    // ==================== Polygon → DOMjudge ====================

    private ConversionResult convertPolygonToDomjudge(Map<String, byte[]> entries, ConvertOptions opts) {
        List<String> warnings = new ArrayList<>();
        Document doc = parseXmlSecure(entries.get("problem.xml"));
        Element root = doc.getDocumentElement();

        String shortName = safeAttr(root, "short-name");
        if (shortName.isBlank()) {
            shortName = opts != null && opts.label() != null ? opts.label().toLowerCase(Locale.ROOT) : "problem";
        }
        String parsedTitle = extractPolygonTitle(doc, shortName);
        String finalTitle = (opts != null && opts.titleOverride() != null && !opts.titleOverride().isBlank())
                ? opts.titleOverride().trim()
                : parsedTitle;

        // 解析 judging / testset
        Element testset = findPrimaryTestset(doc);
        int timeLimitMs = parsePositiveInt(childText(testset, "time-limit"), 1000);
        long memoryBytes = parsePositiveLong(childText(testset, "memory-limit"), 256L * 1024 * 1024);
        int memoryLimitMb = Math.max(16, (int) Math.round(memoryBytes / (1024.0 * 1024.0)));

        if (opts != null && opts.timeLimitMsOverride() != null && opts.timeLimitMsOverride() > 0) {
            timeLimitMs = opts.timeLimitMsOverride();
        }
        if (opts != null && opts.memoryLimitMbOverride() != null && opts.memoryLimitMbOverride() > 0) {
            memoryLimitMb = opts.memoryLimitMbOverride();
        }

        String inputPattern = nonBlankOr(childText(testset, "input-path-pattern"), "tests/%02d");
        String answerPattern = nonBlankOr(childText(testset, "answer-path-pattern"), "tests/%02d.a");

        List<Boolean> sampleFlags = new ArrayList<>();
        if (testset != null) {
            NodeList testNodes = testset.getElementsByTagName("test");
            for (int i = 0; i < testNodes.getLength(); i++) {
                Element t = (Element) testNodes.item(i);
                sampleFlags.add("true".equalsIgnoreCase(t.getAttribute("sample")));
            }
        }
        int declaredCount = parsePositiveInt(childText(testset, "test-count"), sampleFlags.size());
        int testCount = Math.max(declaredCount, sampleFlags.size());

        // 收集测试用例（按 Polygon 序号映射为 DOMjudge 的 data/sample/*.in|ans 与 data/secret/*.in|ans）
        Map<String, byte[]> outEntries = new LinkedHashMap<>();
        int sampleIdx = 0;
        int secretIdx = 0;
        for (int idx = 1; idx <= testCount; idx++) {
            String inPath = formatTestPath(inputPattern, idx);
            String ansPath = formatTestPath(answerPattern, idx);
            byte[] inBytes = entries.get(inPath);
            byte[] ansBytes = entries.get(ansPath);
            if (inBytes == null && ansBytes == null) {
                continue;
            }
            if (inBytes == null) {
                warnings.add("测试点 #" + idx + " 缺少输入文件 (" + inPath + ")，已跳过");
                continue;
            }
            if (ansBytes == null) {
                warnings.add("测试点 #" + idx + " 缺少答案文件 (" + ansPath + ")，已自动补空答案文件");
                ansBytes = new byte[0];
            }
            boolean isSample = (idx - 1) < sampleFlags.size() && sampleFlags.get(idx - 1);
            if (isSample) {
                sampleIdx++;
                String base = String.format("data/sample/%02d", sampleIdx);
                outEntries.put(base + ".in", inBytes);
                outEntries.put(base + ".ans", ansBytes);
            } else {
                secretIdx++;
                String base = String.format("data/secret/%02d", secretIdx);
                outEntries.put(base + ".in", inBytes);
                outEntries.put(base + ".ans", ansBytes);
            }
        }
        if (sampleIdx == 0 && secretIdx == 0) {
            // 兜底扫描 tests/ 下所有成对测试文件
            int fallback = collectFallbackPolygonTests(entries, outEntries);
            secretIdx += fallback;
            if (fallback == 0) {
                warnings.add("未在压缩包中找到测试数据文件（请确认导出的是 Polygon Standard/Linux 完整包而非仅源码包）");
            }
        }

        // 解析 Checker、Interactor 与多轮运行（通信题 run-count >= 2）
        boolean interactive = hasElement(doc, "interactor");
        int runCount = extractPolygonRunCount(doc);
        boolean multiPass = runCount > 1;
        String checkerName = "";
        String checkerSourcePath = "";
        NodeList checkerNodes = doc.getElementsByTagName("checker");
        if (checkerNodes.getLength() > 0) {
            Element checkerEl = (Element) checkerNodes.item(0);
            checkerName = safeAttr(checkerEl, "name");
            NodeList sources = checkerEl.getElementsByTagName("source");
            if (sources.getLength() > 0) {
                checkerSourcePath = normalizeZipPath(((Element) sources.item(0)).getAttribute("path"));
            }
        }

        String checkerType;
        String validationMode;
        String problemType = null;
        String validatorFlags = null;

        if (interactive) {
            checkerType = multiPass ? "interactive_multi_pass" : "custom_interactive";
            validationMode = "custom interactive";
            if (multiPass) {
                problemType = "pass-fail interactive multi-pass";
            }
            String interactorPath = "";
            NodeList interNodes = doc.getElementsByTagName("interactor");
            if (interNodes.getLength() > 0) {
                NodeList sources = ((Element) interNodes.item(0)).getElementsByTagName("source");
                if (sources.getLength() > 0) {
                    interactorPath = normalizeZipPath(((Element) sources.item(0)).getAttribute("path"));
                }
            }
            if (!interactorPath.isEmpty() && entries.containsKey(interactorPath)) {
                outEntries.put("output_validators/interactor/interactor.cpp", entries.get(interactorPath));
                copyPolygonHeaders(entries, outEntries, "output_validators/interactor/");
                boolean hasCustomChecker = false;
                if (!checkerSourcePath.isEmpty() && entries.containsKey(checkerSourcePath)) {
                    outEntries.put("output_validators/interactor/check.cpp", entries.get(checkerSourcePath));
                    hasCustomChecker = true;
                } else if (entries.containsKey("check.cpp")) {
                    outEntries.put("output_validators/interactor/check.cpp", entries.get("check.cpp"));
                    hasCustomChecker = true;
                }
                outEntries.put("output_validators/interactor/build",
                        multiPass
                                ? buildInteractiveMultiPassBuildScript(runCount, hasCustomChecker)
                                : buildInteractiveBuildScript(hasCustomChecker));
            } else {
                warnings.add("检测到交互题标记，但包中未找到 interactor 源码");
            }
        } else if (multiPass) {
            checkerType = "multi_pass";
            validationMode = "custom multi-pass";
            problemType = "pass-fail multi-pass";
            boolean hasCustomChecker = false;
            if (!checkerSourcePath.isEmpty() && entries.containsKey(checkerSourcePath)) {
                outEntries.put("output_validators/multipass/check.cpp", entries.get(checkerSourcePath));
                copyPolygonHeaders(entries, outEntries, "output_validators/multipass/");
                hasCustomChecker = true;
            } else if (entries.containsKey("check.cpp")) {
                outEntries.put("output_validators/multipass/check.cpp", entries.get("check.cpp"));
                copyPolygonHeaders(entries, outEntries, "output_validators/multipass/");
                hasCustomChecker = true;
            }
            outEntries.put("output_validators/multipass/build",
                    buildMultiPassBuildScript(runCount, hasCustomChecker));
        } else {
            String stdShort = normalizeStdCheckerName(checkerName);
            if (FLOAT_CHECKER_FLAGS.containsKey(stdShort)) {
                checkerType = "float_tolerance";
                validationMode = "default";
                validatorFlags = FLOAT_CHECKER_FLAGS.get(stdShort);
            } else if ("fcmp".equals(stdShort)) {
                checkerType = "default";
                validationMode = "default";
                validatorFlags = "case_sensitive space_change_sensitive";
            } else if (DEFAULT_STANDARD_CHECKERS.contains(stdShort) || checkerSourcePath.isEmpty()) {
                checkerType = "default";
                validationMode = "default";
                if (CASE_SENSITIVE_STD_CHECKERS.contains(stdShort)) {
                    validatorFlags = "case_sensitive";
                }
            } else if (entries.containsKey(checkerSourcePath)) {
                checkerType = "custom_testlib";
                validationMode = "custom";
                outEntries.put("output_validators/checker/check.cpp", entries.get(checkerSourcePath));
                boolean copiedTestlib = copyPolygonHeaders(entries, outEntries, "output_validators/checker/");
                if (!copiedTestlib) {
                    warnings.add("自定义 Checker 缺少 files/testlib.h，若 DOMjudge 测评机未预装 testlib.h 可能导致编译失败");
                }
                outEntries.put("output_validators/checker/build", buildTestlibBuildScript("check.cpp", "checker_bin"));
                outEntries.put("output_validators/checker/run", buildTestlibRunScript());
            } else {
                checkerType = "default";
                validationMode = "default";
                warnings.add("未找到自定义 Checker 源码 (" + checkerSourcePath + ")，已回退为默认全文比较");
            }
        }

        // 提取 PDF 题面（可选，不含 PDF 不视为警告）
        byte[] pdfBytes = extractPolygonStatementPdf(doc, entries);
        if (pdfBytes != null) {
            outEntries.put("problem_statement/problem.pdf", pdfBytes);
        }

        // 拷贝参考标程与错误提交（用于 DOMjudge 验题）
        copyPolygonSolutions(doc, entries, outEntries);

        // 写入 DOMjudge 关键元数据文件：domjudge-problem.ini & problem.yaml
        String probId = (opts != null && opts.label() != null && !opts.label().isBlank())
                ? opts.label().trim()
                : shortName;
        String color = opts != null ? opts.color() : null;
        outEntries.put("domjudge-problem.ini", buildDomjudgeIni(probId, finalTitle, timeLimitMs, color));
        outEntries.put("problem.yaml", buildProblemYaml(finalTitle, memoryLimitMb, validationMode, validatorFlags, problemType, runCount));

        byte[] convertedZip = writeZipEntries(outEntries);
        return new ConversionResult(
                "polygon",
                "domjudge",
                shortName,
                finalTitle,
                timeLimitMs,
                memoryLimitMb,
                sampleIdx,
                secretIdx,
                checkerType,
                interactive,
                pdfBytes != null,
                pdfBytes,
                convertedZip,
                warnings
        );
    }

    // ==================== 已有 DOMjudge / ICPC 包标准化 ====================

    private ConversionResult normalizeDomjudgePackage(Map<String, byte[]> entries, ConvertOptions opts) {
        List<String> warnings = new ArrayList<>();
        Map<String, String> ini = entries.containsKey("domjudge-problem.ini")
                ? parseSimpleIni(new String(entries.get("domjudge-problem.ini"), StandardCharsets.UTF_8))
                : Map.of();
        String yamlText = entries.containsKey("problem.yaml")
                ? new String(entries.get("problem.yaml"), StandardCharsets.UTF_8)
                : "";

        String shortName = nonBlankOr(ini.get("short-name"),
                nonBlankOr(ini.get("probid"),
                        nonBlankOr(ini.get("externalid"),
                                nonBlankOr(opts != null ? opts.label() : null, "problem"))));
        String parsedTitle = nonBlankOr(ini.get("name"), extractYamlScalar(yamlText, "name"));
        if (parsedTitle.isBlank()) parsedTitle = shortName;
        String finalTitle = (opts != null && opts.titleOverride() != null && !opts.titleOverride().isBlank())
                ? opts.titleOverride().trim()
                : parsedTitle;

        int timeLimitMs = parseSecondsToMs(ini.get("timelimit"), 1000);
        if (opts != null && opts.timeLimitMsOverride() != null && opts.timeLimitMsOverride() > 0) {
            timeLimitMs = opts.timeLimitMsOverride();
        }
        int memoryLimitMb = parsePositiveInt(extractYamlScalar(yamlText, "memory"), 256);
        if (opts != null && opts.memoryLimitMbOverride() != null && opts.memoryLimitMbOverride() > 0) {
            memoryLimitMb = opts.memoryLimitMbOverride();
        }

        int sampleCount = 0;
        int secretCount = 0;
        byte[] pdfBytes = null;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            String p = e.getKey();
            if (p.startsWith("data/sample/") && p.endsWith(".in")) sampleCount++;
            else if (p.startsWith("data/secret/") && p.endsWith(".in")) secretCount++;
            if (pdfBytes == null && (p.equals("problem_statement/problem.pdf") || p.equals("problem.pdf")
                    || (p.startsWith("problem_statement/") && p.endsWith(".pdf")))) {
                pdfBytes = e.getValue();
            }
        }

        String validation = extractYamlScalar(yamlText, "validation").toLowerCase(Locale.ROOT);
        String typeField = extractYamlScalar(yamlText, "type").toLowerCase(Locale.ROOT);
        boolean interactive = validation.contains("interactive") || typeField.contains("interactive");
        boolean multiPass = validation.contains("multi-pass") || typeField.contains("multi-pass");
        String checkerType = (interactive && multiPass) ? "interactive_multi_pass"
                : multiPass ? "multi_pass"
                : interactive ? "custom_interactive"
                : validation.contains("custom") ? "custom_testlib"
                : yamlText.contains("float_tolerance") ? "float_tolerance"
                : "default";

        Map<String, byte[]> outEntries = new LinkedHashMap<>(entries);
        String probId = (opts != null && opts.label() != null && !opts.label().isBlank())
                ? opts.label().trim()
                : shortName;
        String color = (opts != null && opts.color() != null && !opts.color().isBlank())
                ? opts.color().trim()
                : ini.get("color");
        outEntries.put("domjudge-problem.ini", buildDomjudgeIni(probId, finalTitle, timeLimitMs, color));
        if (!outEntries.containsKey("problem.yaml")) {
            outEntries.put("problem.yaml", buildProblemYaml(finalTitle, memoryLimitMb, "default", null, null, 1));
        }

        return new ConversionResult(
                "domjudge",
                "domjudge",
                shortName,
                finalTitle,
                timeLimitMs,
                memoryLimitMb,
                sampleCount,
                secretCount,
                checkerType,
                interactive,
                pdfBytes != null,
                pdfBytes,
                writeZipEntries(outEntries),
                warnings
        );
    }

    // ==================== 辅助方法 ====================

    private static byte[] buildDomjudgeIni(String probId, String title, int timeLimitMs, String color) {
        StringBuilder sb = new StringBuilder();
        // DOMjudge 9.x ImportProblemService 读取 short-name 作为比赛内题号 (contestproblem.shortname)
        sb.append("short-name = '").append(escapeSingleQuotes(probId)).append("'\n");
        sb.append("name = '").append(escapeSingleQuotes(title)).append("'\n");
        double sec = timeLimitMs / 1000.0;
        String secStr = (timeLimitMs % 1000 == 0) ? String.valueOf(timeLimitMs / 1000) : String.format(Locale.ROOT, "%.3f", sec);
        sb.append("timelimit = '").append(secStr).append("'\n");
        if (color != null && !color.isBlank()) {
            sb.append("color = '").append(escapeSingleQuotes(color.trim())).append("'\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildProblemYaml(String title, int memoryLimitMb, String validationMode,
                                           String validatorFlags, String problemType, int validationPasses) {
        StringBuilder sb = new StringBuilder();
        sb.append("name: '").append(escapeSingleQuotes(title)).append("'\n");
        if (problemType != null && !problemType.isBlank()) {
            sb.append("type: ").append(problemType).append("\n");
        }
        sb.append("limits:\n");
        sb.append("  memory: ").append(memoryLimitMb).append("\n");
        if (validationPasses > 1) {
            sb.append("  validation_passes: ").append(validationPasses).append("\n");
        }
        sb.append("validation: ").append(validationMode).append("\n");
        if (validatorFlags != null && !validatorFlags.isBlank()) {
            sb.append("validator_flags: ").append(validatorFlags).append("\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 拷贝 Polygon files/ 目录下的 testlib.h 与其他 .h/.hpp 头文件，返回是否包含 testlib.h。 */
    private static boolean copyPolygonHeaders(Map<String, byte[]> entries, Map<String, byte[]> outEntries, String targetDir) {
        boolean hasTestlib = false;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            String p = e.getKey();
            if (p.startsWith("files/") && (p.endsWith(".h") || p.endsWith(".hpp"))) {
                String fn = p.substring(p.lastIndexOf('/') + 1);
                if (!fn.isEmpty()) {
                    outEntries.put(targetDir + fn, e.getValue());
                    if ("testlib.h".equals(fn)) hasTestlib = true;
                }
            }
        }
        return hasTestlib;
    }

    /** 从 problem.xml 提取多轮运行次数（<judging run-count="2"> 或 <property name="runTwice" value="true"/>）。 */
    private static int extractPolygonRunCount(Document doc) {
        int count = 1;
        NodeList judgingNodes = doc.getElementsByTagName("judging");
        if (judgingNodes.getLength() > 0) {
            String rc = safeAttr((Element) judgingNodes.item(0), "run-count");
            count = Math.max(count, parsePositiveInt(rc, 1));
        }
        NodeList props = doc.getElementsByTagName("property");
        for (int i = 0; i < props.getLength(); i++) {
            Element el = (Element) props.item(i);
            String name = safeAttr(el, "name");
            String val = safeAttr(el, "value");
            if (("runTwice".equalsIgnoreCase(name) || "run-twice".equalsIgnoreCase(name))
                    && "true".equalsIgnoreCase(val)) {
                count = Math.max(count, 2);
            }
        }
        return count;
    }

    /**
     * DOMjudge 9.x 非交互式通信题（multi-pass）构建脚本：
     * 前 runCount-1 轮将选手 stdout 写入 $FEEDBACK_DIR/nextpass.in 并返回 42 触发下轮；
     * 最后一轮调用 checker_bin（或默认比对）使用首轮原始输入 + 最终输出 + 标准答案终判。
     */
    private static byte[] buildMultiPassBuildScript(int runCount, boolean hasCustomChecker) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/sh\nset -e\n");
        if (hasCustomChecker) {
            sb.append("g++ -O2 -std=gnu++17 -o checker_bin check.cpp\n");
        }
        sb.append("cat <<'__DOMJUDGE_MP_EOF__' > run\n");
        sb.append("#!/bin/sh\n");
        sb.append("DIR=$(dirname \"$0\")\n");
        sb.append("INPUT=\"$1\"\n");
        sb.append("ANSWER=\"$2\"\n");
        sb.append("FEEDBACK_DIR=\"$3\"\n");
        sb.append("PASS_FILE=\"$FEEDBACK_DIR/pass_count.txt\"\n");
        sb.append("ORIG_IN=\"$FEEDBACK_DIR/orig_input.in\"\n");
        sb.append("if [ -f \"$PASS_FILE\" ]; then\n");
        sb.append("  PASS=$(cat \"$PASS_FILE\")\n");
        sb.append("  PASS=$((PASS + 1))\n");
        sb.append("else\n");
        sb.append("  PASS=1\n");
        sb.append("  cp \"$INPUT\" \"$ORIG_IN\"\n");
        sb.append("fi\n");
        sb.append("echo \"$PASS\" > \"$PASS_FILE\"\n");
        sb.append("if [ \"$PASS\" -lt ").append(runCount).append(" ]; then\n");
        sb.append("  cat > \"$FEEDBACK_DIR/nextpass.in\"\n");
        sb.append("  exit 42\n");
        sb.append("fi\n");
        sb.append("TEAM_OUT=\"$FEEDBACK_DIR/team_output.tmp\"\n");
        sb.append("cat > \"$TEAM_OUT\"\n");
        if (hasCustomChecker) {
            sb.append("\"$DIR/checker_bin\" \"$ORIG_IN\" \"$TEAM_OUT\" \"$ANSWER\" 2> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
            sb.append("RC=$?\n");
        } else {
            sb.append("diff -bB \"$ANSWER\" \"$TEAM_OUT\" > \"$FEEDBACK_DIR/judgemessage.txt\" 2>&1\n");
            sb.append("RC=$?\n");
        }
        sb.append("rm -f \"$TEAM_OUT\"\n");
        sb.append("if [ \"$RC\" -eq 0 ]; then exit 42; else exit 43; fi\n");
        sb.append("__DOMJUDGE_MP_EOF__\n");
        sb.append("chmod 0755 run\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * DOMjudge 9.x 交互式多轮通信题（interactive multi-pass）构建脚本：
     * 前 runCount-1 轮将 interactor 输出的 tout 直接写入 $FEEDBACK_DIR/nextpass.in 传入下轮；
     * 最后一轮执行 interactor + 可选 checker 终判。
     */
    private static byte[] buildInteractiveMultiPassBuildScript(int runCount, boolean hasCustomChecker) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/sh\nset -e\n");
        sb.append("g++ -O2 -std=gnu++17 -o interactor_bin interactor.cpp\n");
        if (hasCustomChecker) {
            sb.append("g++ -O2 -std=gnu++17 -o checker_bin check.cpp\n");
        }
        sb.append("cat <<'__DOMJUDGE_IMP_EOF__' > run\n");
        sb.append("#!/bin/sh\n");
        sb.append("DIR=$(dirname \"$0\")\n");
        sb.append("INPUT=\"$1\"\n");
        sb.append("ANSWER=\"$2\"\n");
        sb.append("FEEDBACK_DIR=\"$3\"\n");
        sb.append("PASS_FILE=\"$FEEDBACK_DIR/pass_count.txt\"\n");
        sb.append("ORIG_IN=\"$FEEDBACK_DIR/orig_input.in\"\n");
        sb.append("if [ -f \"$PASS_FILE\" ]; then\n");
        sb.append("  PASS=$(cat \"$PASS_FILE\")\n");
        sb.append("  PASS=$((PASS + 1))\n");
        sb.append("else\n");
        sb.append("  PASS=1\n");
        sb.append("  cp \"$INPUT\" \"$ORIG_IN\"\n");
        sb.append("fi\n");
        sb.append("echo \"$PASS\" > \"$PASS_FILE\"\n");
        sb.append("if [ \"$PASS\" -lt ").append(runCount).append(" ]; then\n");
        sb.append("  \"$DIR/interactor_bin\" \"$INPUT\" \"$FEEDBACK_DIR/nextpass.in\" \"$ANSWER\" 2> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
        sb.append("  RC=$?\n");
        sb.append("  if [ \"$RC\" -ne 0 ]; then rm -f \"$FEEDBACK_DIR/nextpass.in\"; exit 43; fi\n");
        sb.append("  exit 42\n");
        sb.append("fi\n");
        sb.append("TOUT=\"$FEEDBACK_DIR/interactor_out.tmp\"\n");
        sb.append("\"$DIR/interactor_bin\" \"$INPUT\" \"$TOUT\" \"$ANSWER\" 2>> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
        sb.append("RC=$?\n");
        sb.append("if [ \"$RC\" -ne 0 ]; then rm -f \"$TOUT\"; exit 43; fi\n");
        if (hasCustomChecker) {
            sb.append("\"$DIR/checker_bin\" \"$ORIG_IN\" \"$TOUT\" \"$ANSWER\" 2>> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
            sb.append("RC=$?\n");
            sb.append("rm -f \"$TOUT\"\n");
            sb.append("if [ \"$RC\" -ne 0 ]; then exit 43; fi\n");
        } else {
            sb.append("rm -f \"$TOUT\"\n");
        }
        sb.append("exit 42\n");
        sb.append("__DOMJUDGE_IMP_EOF__\n");
        sb.append("chmod 0755 run\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildTestlibBuildScript(String sourceName, String outputName) {
        String script = "#!/bin/sh\nset -e\ng++ -O2 -std=gnu++17 -o " + outputName + " " + sourceName + "\n";
        return script.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * DOMjudge 交互题构建脚本：编译 interactor（及可选 checker）并在构建目录内现场生成可执行 runjury，
     * 避免沙箱内对预先解压文件执行 chmod 报 Operation not permitted。
     * DOMjudge 9.x run-interactive.sh 约定调用：
     * {@code runjury <testin> <testout> <feedbackdir>}（stdin/stdout 已双向管道连接选手程序），
     * 退出码 42 = Accepted，43 = Wrong Answer。
     */
    private static byte[] buildInteractiveBuildScript(boolean hasCustomChecker) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/sh\nset -e\n");
        sb.append("g++ -O2 -std=gnu++17 -o interactor_bin interactor.cpp\n");
        if (hasCustomChecker) {
            sb.append("g++ -O2 -std=gnu++17 -o checker_bin check.cpp\n");
        }
        sb.append("cat <<'__DOMJUDGE_RUNJURY_EOF__' > run\n");
        sb.append("#!/bin/sh\n");
        sb.append("DIR=$(dirname \"$0\")\n");
        sb.append("INPUT=\"$1\"\n");
        sb.append("ANSWER=\"$2\"\n");
        sb.append("FEEDBACK_DIR=\"$3\"\n");
        sb.append("TOUT=\"$FEEDBACK_DIR/interactor_out.tmp\"\n");
        sb.append("\"$DIR/interactor_bin\" \"$INPUT\" \"$TOUT\" \"$ANSWER\" 2> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
        sb.append("RC=$?\n");
        sb.append("if [ \"$RC\" -ne 0 ]; then\n");
        sb.append("  rm -f \"$TOUT\"\n");
        sb.append("  exit 43\n");
        sb.append("fi\n");
        if (hasCustomChecker) {
            sb.append("\"$DIR/checker_bin\" \"$INPUT\" \"$TOUT\" \"$ANSWER\" 2>> \"$FEEDBACK_DIR/judgemessage.txt\"\n");
            sb.append("RC=$?\n");
            sb.append("rm -f \"$TOUT\"\n");
            sb.append("if [ \"$RC\" -ne 0 ]; then\n");
            sb.append("  exit 43\n");
            sb.append("fi\n");
        } else {
            sb.append("rm -f \"$TOUT\"\n");
        }
        sb.append("exit 42\n");
        sb.append("__DOMJUDGE_RUNJURY_EOF__\n");
        sb.append("chmod 0755 run\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildTestlibRunScript() {
        // DOMjudge output validator contract:
        // args: $1=input_file $2=judge_answer $3=feedback_dir; team_output on stdin
        // exit 42 = Accepted, exit 43 = Wrong Answer
        String script = "#!/bin/sh\n"
                + "DIR=$(dirname \"$0\")\n"
                + "INPUT=\"$1\"\n"
                + "ANSWER=\"$2\"\n"
                + "FEEDBACK_DIR=\"$3\"\n"
                + "TEAM_OUT=\"$FEEDBACK_DIR/team_output.tmp\"\n"
                + "cat > \"$TEAM_OUT\"\n"
                + "\"$DIR/checker_bin\" \"$INPUT\" \"$TEAM_OUT\" \"$ANSWER\" 2> \"$FEEDBACK_DIR/judgemessage.txt\"\n"
                + "RC=$?\n"
                + "rm -f \"$TEAM_OUT\"\n"
                + "if [ \"$RC\" -eq 0 ]; then\n"
                + "  exit 42\n"
                + "else\n"
                + "  exit 43\n"
                + "fi\n";
        return script.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] extractPolygonStatementPdf(Document doc, Map<String, byte[]> entries) {
        List<String> preferred = new ArrayList<>();
        NodeList stmtNodes = doc.getElementsByTagName("statement");
        for (int i = 0; i < stmtNodes.getLength(); i++) {
            Element el = (Element) stmtNodes.item(i);
            String type = el.getAttribute("type");
            String path = normalizeZipPath(el.getAttribute("path"));
            String lang = el.getAttribute("language").toLowerCase(Locale.ROOT);
            if ("application/pdf".equalsIgnoreCase(type) || path.endsWith(".pdf")) {
                if (lang.contains("chinese") || lang.contains("zh")) {
                    preferred.add(0, path);
                } else {
                    preferred.add(path);
                }
            }
        }
        preferred.add("statements/.pdf/chinese/problem.pdf");
        preferred.add("statements/.pdf/english/problem.pdf");
        preferred.add("statements/chinese/problem.pdf");
        preferred.add("statements/english/problem.pdf");
        for (String p : preferred) {
            if (entries.containsKey(p)) return entries.get(p);
        }
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().startsWith("statements/") && e.getKey().endsWith(".pdf")) {
                return e.getValue();
            }
        }
        return null;
    }

    private static void copyPolygonSolutions(Document doc, Map<String, byte[]> entries, Map<String, byte[]> outEntries) {
        NodeList solNodes = doc.getElementsByTagName("solution");
        for (int i = 0; i < solNodes.getLength(); i++) {
            Element sol = (Element) solNodes.item(i);
            String tag = sol.getAttribute("tag").toLowerCase(Locale.ROOT);
            String bucket = switch (tag) {
                case "main", "accepted" -> "accepted";
                case "wrong-answer", "rejected" -> "wrong_answer";
                case "time-limit-exceeded", "time-limit-exceeded-or-accepted" -> "time_limit_exceeded";
                case "memory-limit-exceeded", "run-time-error" -> "run_time_error";
                default -> null;
            };
            if (bucket == null) continue;
            NodeList sources = sol.getElementsByTagName("source");
            if (sources.getLength() == 0) continue;
            String srcPath = normalizeZipPath(((Element) sources.item(0)).getAttribute("path"));
            byte[] bytes = entries.get(srcPath);
            if (bytes == null) continue;
            String fileName = srcPath.contains("/") ? srcPath.substring(srcPath.lastIndexOf('/') + 1) : srcPath;
            outEntries.put("submissions/" + bucket + "/" + fileName, bytes);
        }
    }

    private static int collectFallbackPolygonTests(Map<String, byte[]> entries, Map<String, byte[]> outEntries) {
        List<String> inputs = new ArrayList<>();
        for (String key : entries.keySet()) {
            if (key.startsWith("tests/") && !key.endsWith(".a") && !key.endsWith("/") && entries.containsKey(key + ".a")) {
                inputs.add(key);
            }
        }
        inputs.sort(Comparator.naturalOrder());
        int count = 0;
        for (String inPath : inputs) {
            count++;
            String base = String.format("data/secret/%02d", count);
            outEntries.put(base + ".in", entries.get(inPath));
            outEntries.put(base + ".ans", entries.get(inPath + ".a"));
        }
        return count;
    }

    private static String extractPolygonTitle(Document doc, String fallback) {
        NodeList nameNodes = doc.getElementsByTagName("name");
        String english = null;
        String first = null;
        for (int i = 0; i < nameNodes.getLength(); i++) {
            Element el = (Element) nameNodes.item(i);
            String val = el.getAttribute("value").trim();
            if (val.isEmpty()) continue;
            String lang = el.getAttribute("language").toLowerCase(Locale.ROOT);
            if (lang.contains("chinese") || lang.contains("zh")) return val;
            if (lang.contains("english") || lang.equals("en")) english = val;
            if (first == null) first = val;
        }
        return english != null ? english : (first != null ? first : fallback);
    }

    private static Element findPrimaryTestset(Document doc) {
        NodeList sets = doc.getElementsByTagName("testset");
        if (sets.getLength() == 0) return null;
        for (int i = 0; i < sets.getLength(); i++) {
            Element el = (Element) sets.item(i);
            if ("tests".equalsIgnoreCase(el.getAttribute("name"))) return el;
        }
        return (Element) sets.item(0);
    }

    private static String normalizeStdCheckerName(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("std::")) s = s.substring(5);
        if (s.endsWith(".cpp")) s = s.substring(0, s.length() - 4);
        return s;
    }

    private static String formatTestPath(String pattern, int idx) {
        try {
            return normalizeZipPath(String.format(Locale.ROOT, pattern, idx));
        } catch (Exception e) {
            return String.format("tests/%02d", idx);
        }
    }

    private static Document parseXmlSecure(byte[] xmlBytes) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xmlBytes));
        } catch (Exception e) {
            throw ApiException.badRequest("解析 problem.xml 失败: " + e.getMessage());
        }
    }

    /** 读取 ZIP 并自动剥离可选单层顶层目录（防 Zip Slip 与 ZIP 炸弹）。 */
    static Map<String, byte[]> readZipEntries(byte[] zipBytes) {
        Map<String, byte[]> raw = new LinkedHashMap<>();
        long totalBytes = 0;
        int entryCount = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                if (++entryCount > MAX_ENTRIES) {
                    throw ApiException.badRequest("压缩包内文件数超过限制（最多 " + MAX_ENTRIES + " 个）");
                }
                if (entry.isDirectory()) continue;
                String name = normalizeZipPath(entry.getName());
                if (name.isEmpty() || name.startsWith("__MACOSX/")) continue;
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                int len;
                while ((len = zis.read(buf)) > 0) {
                    totalBytes += len;
                    if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                        throw ApiException.badRequest("压缩包解压后体积超过 512MB 安全限制");
                    }
                    bos.write(buf, 0, len);
                }
                raw.put(name, bos.toByteArray());
            }
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw ApiException.badRequest("无法解压 ZIP 文件（请确认文件未损坏）: " + e.getMessage());
        }

        // 若所有条目都在同一顶层目录下（例如 "my-problem/problem.xml"），自动剥离该前缀
        if (!raw.containsKey("problem.xml") && !raw.containsKey("problem.yaml") && !raw.containsKey("domjudge-problem.ini")) {
            Set<String> topDirs = new HashSet<>();
            for (String k : raw.keySet()) {
                int slash = k.indexOf('/');
                if (slash > 0) topDirs.add(k.substring(0, slash + 1));
                else topDirs.add("");
            }
            if (topDirs.size() == 1) {
                String prefix = topDirs.iterator().next();
                if (!prefix.isEmpty()) {
                    Map<String, byte[]> stripped = new LinkedHashMap<>();
                    for (Map.Entry<String, byte[]> e : raw.entrySet()) {
                        stripped.put(e.getKey().substring(prefix.length()), e.getValue());
                    }
                    return stripped;
                }
            }
        }
        return raw;
    }

    static byte[] writeZipEntries(Map<String, byte[]> entries) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                zos.putNextEntry(ze);
                zos.write(e.getValue());
                zos.closeEntry();
            }
        } catch (IOException e) {
            throw new RuntimeException("生成转换后题包 ZIP 失败", e);
        }
        return bos.toByteArray();
    }

    private static String normalizeZipPath(String raw) {
        if (raw == null) return "";
        String p = raw.replace('\\', '/').trim();
        while (p.startsWith("/")) p = p.substring(1);
        if (p.contains("..")) {
            throw ApiException.badRequest("压缩包包含非法路径（含 ..）: " + raw);
        }
        return p;
    }

    private static Map<String, String> parseSimpleIni(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        if (text == null) return map;
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) continue;
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            String key = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String val = trimmed.substring(eq + 1).trim();
            if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                val = val.substring(1, val.length() - 1);
            }
            map.put(key, val);
        }
        return map;
    }

    private static String extractYamlScalar(String yaml, String key) {
        if (yaml == null || yaml.isBlank()) return "";
        Matcher m = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*:\\s*(.+)$").matcher(yaml);
        if (!m.find()) return "";
        String val = m.group(1).trim();
        if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
            val = val.substring(1, val.length() - 1);
        }
        return val;
    }

    private static boolean hasElement(Document doc, String tag) {
        return doc.getElementsByTagName(tag).getLength() > 0;
    }

    private static String childText(Element parent, String tag) {
        if (parent == null) return "";
        NodeList list = parent.getElementsByTagName(tag);
        return list.getLength() > 0 ? list.item(0).getTextContent().trim() : "";
    }

    private static String safeAttr(Element el, String attr) {
        return el == null ? "" : el.getAttribute(attr).trim();
    }

    private static String nonBlankOr(String v, String def) {
        return (v == null || v.isBlank()) ? def : v.trim();
    }

    private static int parsePositiveInt(String s, int def) {
        if (s == null || s.isBlank()) return def;
        try {
            int v = Integer.parseInt(s.trim());
            return v > 0 ? v : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long parsePositiveLong(String s, long def) {
        if (s == null || s.isBlank()) return def;
        try {
            long v = Long.parseLong(s.trim());
            return v > 0 ? v : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int parseSecondsToMs(String s, int def) {
        if (s == null || s.isBlank()) return def;
        try {
            double sec = Double.parseDouble(s.trim());
            return sec > 0 ? (int) Math.round(sec * 1000.0) : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String escapeSingleQuotes(String s) {
        return s == null ? "" : s.replace("'", "");
    }
}
