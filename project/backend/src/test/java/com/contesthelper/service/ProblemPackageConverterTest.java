package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ProblemPackageConverterTest {

    private final ProblemPackageConverter converter = new ProblemPackageConverter();

    @Test
    void convertsStandardPolygonPackageToDomjudge() throws Exception {
        String problemXml = """
                <?xml version="1.0" encoding="utf-8" standalone="no"?>
                <problem short-name="a-plus-b" revision="5">
                  <names>
                    <name language="english" value="A Plus B"/>
                    <name language="chinese" value="A 加 B 问题"/>
                  </names>
                  <judging>
                    <testset name="tests">
                      <time-limit>2000</time-limit>
                      <memory-limit>536870912</memory-limit>
                      <input-path-pattern>tests/%02d</input-path-pattern>
                      <answer-path-pattern>tests/%02d.a</answer-path-pattern>
                      <tests>
                        <test method="manual" sample="true"/>
                        <test method="manual"/>
                        <test method="manual"/>
                      </tests>
                    </testset>
                  </judging>
                  <assets>
                    <checker name="std::wcmp.cpp" type="testlib"/>
                    <solutions>
                      <solution tag="main"><source path="solutions/main.cpp"/></solution>
                      <solution tag="wrong-answer"><source path="solutions/wa.cpp"/></solution>
                    </solutions>
                  </assets>
                </problem>
                """;

        byte[] fakePdf = "%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("a-plus-b-5$linux/problem.xml", utf8(problemXml));
        files.put("a-plus-b-5$linux/tests/01", utf8("1 2\n"));
        files.put("a-plus-b-5$linux/tests/01.a", utf8("3\n"));
        files.put("a-plus-b-5$linux/tests/02", utf8("10 20\n"));
        files.put("a-plus-b-5$linux/tests/02.a", utf8("30\n"));
        files.put("a-plus-b-5$linux/tests/03", utf8("-5 5\n"));
        files.put("a-plus-b-5$linux/tests/03.a", utf8("0\n"));
        files.put("a-plus-b-5$linux/statements/.pdf/chinese/problem.pdf", fakePdf);
        files.put("a-plus-b-5$linux/solutions/main.cpp", utf8("int main(){return 0;}"));
        files.put("a-plus-b-5$linux/solutions/wa.cpp", utf8("int main(){return 1;}"));

        byte[] zip = buildZip(files);
        ProblemPackageConverter.ConversionResult res = converter.parseAndConvert(
                zip, new ProblemPackageConverter.ConvertOptions("domjudge", "A", null, "#ef4444", null, null));

        assertEquals("polygon", res.detectedFormat());
        assertEquals("domjudge", res.targetFormat());
        assertEquals("a-plus-b", res.shortName());
        assertEquals("A 加 B 问题", res.title());
        assertEquals(2000, res.timeLimitMs());
        assertEquals(512, res.memoryLimitMb());
        assertEquals(1, res.sampleCount());
        assertEquals(2, res.secretCount());
        assertEquals("default", res.checkerType());
        assertFalse(res.interactive());
        assertTrue(res.hasStatementPdf());
        assertArrayEquals(fakePdf, res.statementPdfBytes());

        Map<String, byte[]> out = unzip(res.convertedZipBytes());
        assertTrue(out.containsKey("domjudge-problem.ini"));
        assertTrue(out.containsKey("problem.yaml"));
        assertTrue(out.containsKey("data/sample/01.in"));
        assertTrue(out.containsKey("data/sample/01.ans"));
        assertTrue(out.containsKey("data/secret/01.in"));
        assertTrue(out.containsKey("data/secret/01.ans"));
        assertTrue(out.containsKey("data/secret/02.in"));
        assertTrue(out.containsKey("data/secret/02.ans"));
        assertTrue(out.containsKey("problem_statement/problem.pdf"));
        assertTrue(out.containsKey("submissions/accepted/main.cpp"));
        assertTrue(out.containsKey("submissions/wrong_answer/wa.cpp"));

        String ini = new String(out.get("domjudge-problem.ini"), StandardCharsets.UTF_8);
        assertTrue(ini.contains("short-name = 'A'"));
        assertTrue(ini.contains("timelimit = '2'"));
        assertTrue(ini.contains("color = '#ef4444'"));

        String yaml = new String(out.get("problem.yaml"), StandardCharsets.UTF_8);
        assertTrue(yaml.contains("memory: 512"));
        assertTrue(yaml.contains("validation: default"));
    }

    @Test
    void convertsPolygonFloatAndCustomTestlibCheckers() throws Exception {
        String floatXml = """
                <?xml version="1.0" encoding="utf-8"?>
                <problem short-name="geometry-eps">
                  <names><name language="english" value="Geometry Eps"/></names>
                  <judging>
                    <testset name="tests">
                      <time-limit>1500</time-limit>
                      <memory-limit>268435456</memory-limit>
                      <tests><test sample="true"/></tests>
                    </testset>
                  </judging>
                  <assets>
                    <checker name="std::rcmp6.cpp" type="testlib"/>
                  </assets>
                </problem>
                """;
        Map<String, byte[]> floatFiles = new LinkedHashMap<>();
        floatFiles.put("problem.xml", utf8(floatXml));
        floatFiles.put("tests/01", utf8("1\n"));
        floatFiles.put("tests/01.a", utf8("1.000000\n"));

        var floatRes = converter.parseAndConvert(
                buildZip(floatFiles),
                new ProblemPackageConverter.ConvertOptions("domjudge", "B", null, "#3b82f6", null, null));
        assertEquals("float_tolerance", floatRes.checkerType());
        Map<String, byte[]> floatOut = unzip(floatRes.convertedZipBytes());
        String floatYaml = new String(floatOut.get("problem.yaml"), StandardCharsets.UTF_8);
        assertTrue(floatYaml.contains("validator_flags: float_tolerance 1e-6"));

        String customXml = """
                <?xml version="1.0" encoding="utf-8"?>
                <problem short-name="spj-construct">
                  <names><name language="english" value="Constructive SPJ"/></names>
                  <judging>
                    <testset name="tests">
                      <time-limit>1000</time-limit>
                      <memory-limit>268435456</memory-limit>
                      <tests><test sample="true"/><test/></tests>
                    </testset>
                  </judging>
                  <assets>
                    <checker type="testlib">
                      <source path="files/check.cpp"/>
                    </checker>
                  </assets>
                </problem>
                """;
        Map<String, byte[]> customFiles = new LinkedHashMap<>();
        customFiles.put("problem.xml", utf8(customXml));
        customFiles.put("tests/01", utf8("3\n"));
        customFiles.put("tests/01.a", utf8("1 2 3\n"));
        customFiles.put("tests/02", utf8("4\n"));
        customFiles.put("tests/02.a", utf8("1 2 3 4\n"));
        customFiles.put("files/check.cpp", utf8("#include \"testlib.h\"\nint main(int argc, char** argv){registerTestlibCmd(argc, argv); quitf(_ok, \"ok\");}\n"));
        customFiles.put("files/testlib.h", utf8("// testlib stub\n"));

        var customRes = converter.parseAndConvert(
                buildZip(customFiles),
                new ProblemPackageConverter.ConvertOptions("domjudge", "C", null, "#22c55e", null, null));
        assertEquals("custom_testlib", customRes.checkerType());
        Map<String, byte[]> customOut = unzip(customRes.convertedZipBytes());
        String customYaml = new String(customOut.get("problem.yaml"), StandardCharsets.UTF_8);
        assertTrue(customYaml.contains("validation: custom"));
        assertTrue(customOut.containsKey("output_validators/checker/check.cpp"));
        assertTrue(customOut.containsKey("output_validators/checker/testlib.h"));
        assertTrue(customOut.containsKey("output_validators/checker/build"));
        assertTrue(customOut.containsKey("output_validators/checker/run"));
    }

    @Test
    void convertsPolygonInteractiveWithInteractorAndChecker() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="utf-8"?>
                <problem short-name="interactive-demo">
                  <names><name language="chinese" value="交互题测试"/></names>
                  <judging>
                    <testset name="tests">
                      <time-limit>1000</time-limit>
                      <memory-limit>268435456</memory-limit>
                      <tests><test/><test/></tests>
                    </testset>
                  </judging>
                  <assets>
                    <checker type="testlib"><source path="files/checker.cpp"/></checker>
                    <interactor><source path="files/interactor.cpp"/></interactor>
                  </assets>
                </problem>
                """;
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("problem.xml", utf8(xml));
        files.put("tests/01", utf8("1\n"));
        files.put("tests/01.a", utf8("OK\n"));
        files.put("tests/02", utf8("2\n"));
        files.put("tests/02.a", utf8("OK\n"));
        files.put("files/interactor.cpp", utf8("// interactor\n"));
        files.put("files/checker.cpp", utf8("// checker\n"));
        files.put("files/testlib.h", utf8("// testlib\n"));

        var res = converter.parseAndConvert(
                buildZip(files),
                new ProblemPackageConverter.ConvertOptions("domjudge", "P", null, "#a855f7", null, null));
        assertTrue(res.interactive());
        assertEquals("custom_interactive", res.checkerType());
        Map<String, byte[]> out = unzip(res.convertedZipBytes());
        String yaml = new String(out.get("problem.yaml"), StandardCharsets.UTF_8);
        assertTrue(yaml.contains("validation: custom interactive"));
        assertTrue(out.containsKey("output_validators/interactor/interactor.cpp"));
        assertTrue(out.containsKey("output_validators/interactor/check.cpp"));
        assertTrue(out.containsKey("output_validators/interactor/testlib.h"));
        assertTrue(out.containsKey("output_validators/interactor/build"));
        String buildScript = new String(out.get("output_validators/interactor/build"), StandardCharsets.UTF_8);
        assertTrue(buildScript.contains("g++ -O2 -std=gnu++17 -o interactor_bin interactor.cpp"));
        assertTrue(buildScript.contains("g++ -O2 -std=gnu++17 -o checker_bin check.cpp"));
        assertTrue(buildScript.contains("> run\n"));
        assertTrue(buildScript.contains("chmod 0755 run"));
    }

    @Test
    void convertsPolygonMultiPassCommunicationProblem() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="utf-8"?>
                <problem short-name="alice-bob-comm">
                  <names><name language="chinese" value="双人通信编码"/></names>
                  <judging run-count="2">
                    <testset name="tests">
                      <time-limit>1000</time-limit>
                      <memory-limit>268435456</memory-limit>
                      <tests><test sample="true"/><test/></tests>
                    </testset>
                  </judging>
                  <assets>
                    <checker type="testlib"><source path="files/check.cpp"/></checker>
                  </assets>
                </problem>
                """;
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("problem.xml", utf8(xml));
        files.put("tests/01", utf8("encode 7\n"));
        files.put("tests/01.a", utf8("7\n"));
        files.put("tests/02", utf8("encode 123\n"));
        files.put("tests/02.a", utf8("123\n"));
        files.put("files/check.cpp", utf8("// spj\n"));
        files.put("files/testlib.h", utf8("// testlib\n"));

        var res = converter.parseAndConvert(
                buildZip(files),
                new ProblemPackageConverter.ConvertOptions("domjudge", "M", null, "#06b6d4", null, null));
        assertEquals("multi_pass", res.checkerType());
        assertFalse(res.interactive());
        Map<String, byte[]> out = unzip(res.convertedZipBytes());
        String yaml = new String(out.get("problem.yaml"), StandardCharsets.UTF_8);
        assertTrue(yaml.contains("type: pass-fail multi-pass"));
        assertTrue(yaml.contains("validation_passes: 2"));
        assertTrue(yaml.contains("validation: custom multi-pass"));
        assertTrue(out.containsKey("output_validators/multipass/check.cpp"));
        assertTrue(out.containsKey("output_validators/multipass/testlib.h"));
        assertTrue(out.containsKey("output_validators/multipass/build"));
        String buildScript = new String(out.get("output_validators/multipass/build"), StandardCharsets.UTF_8);
        assertTrue(buildScript.contains("nextpass.in"));
    }

    @Test
    void normalizesExistingDomjudgePackageWithOverrides() throws Exception {
        Map<String, byte[]> dj = new LinkedHashMap<>();
        dj.put("domjudge-problem.ini", utf8("short-name = 'OLD'\ntimelimit = '1'\ncolor = '#000000'\n"));
        dj.put("problem.yaml", utf8("name: Old Name\nlimits:\n  memory: 256\n"));
        dj.put("data/sample/01.in", utf8("1\n"));
        dj.put("data/sample/01.ans", utf8("1\n"));
        dj.put("data/secret/01.in", utf8("2\n"));
        dj.put("data/secret/01.ans", utf8("2\n"));

        var res = converter.parseAndConvert(
                buildZip(dj),
                new ProblemPackageConverter.ConvertOptions("domjudge", "D", "新题名", "#eab308", 3000, 1024));

        assertEquals("domjudge", res.detectedFormat());
        assertEquals("新题名", res.title());
        assertEquals(3000, res.timeLimitMs());
        assertEquals(1024, res.memoryLimitMb());
        assertEquals(1, res.sampleCount());
        assertEquals(1, res.secretCount());

        Map<String, byte[]> out = unzip(res.convertedZipBytes());
        String ini = new String(out.get("domjudge-problem.ini"), StandardCharsets.UTF_8);
        assertTrue(ini.contains("short-name = 'D'"));
        assertTrue(ini.contains("timelimit = '3'"));
        assertTrue(ini.contains("color = '#eab308'"));
    }

    @Test
    void rejectsZipSlipEntries() throws Exception {
        Map<String, byte[]> evil = new LinkedHashMap<>();
        evil.put("../evil.txt", utf8("boom"));
        byte[] zip = buildZip(evil);
        assertThrows(ApiException.class, () -> converter.parseAndConvert(
                zip, new ProblemPackageConverter.ConvertOptions("domjudge", "A", null, null, null, null)));
    }

    @Test
    void polygonSignedUrlMatchesOfficialSha512Spec() {
        String url = PolygonApiClient.buildSignedUrl(
                "https://polygon.codeforces.com/api",
                "problem.packages",
                "myKey",
                "mySecret",
                Map.of("problemId", "12345"),
                1700000000L,
                "abc123"
        );
        String expectedToHash = "abc123/problem.packages?apiKey=myKey&problemId=12345&time=1700000000#mySecret";
        String expectedSig = "abc123" + PolygonApiClient.sha512Hex(expectedToHash);
        assertTrue(url.startsWith("https://polygon.codeforces.com/api/problem.packages?apiKey=myKey&problemId=12345&time=1700000000&apiSig="));
        assertTrue(url.endsWith("apiSig=" + expectedSig));
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildZip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private static Map<String, byte[]> unzip(byte[] zipBytes) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    out.put(entry.getName(), zis.readAllBytes());
                }
                zis.closeEntry();
            }
        }
        return out;
    }
}
