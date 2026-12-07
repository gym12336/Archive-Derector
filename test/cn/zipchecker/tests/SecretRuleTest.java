package cn.zipchecker.tests;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.Inspection;
import cn.zipchecker.core.InspectionEngine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class SecretRuleTest {
    private static final String FAKE_OPENAI = "sk-testsecret1234567890abcd";
    private static final String WRAPPER = "03_示例项目/";

    private SecretRuleTest() {
    }

    public static void main(String[] args) throws Exception {
        Path plugins = Path.of(args[0]);
        Path work = Path.of(args[1]);

        Path clean = zip(work.resolve("clean.zip"), Map.of(
            WRAPPER + "project/README.md", bytes("# 示例\n\n没有敏感信息。\n"),
            WRAPPER + "project/LICENSE", bytes("MIT\n")));
        require(status(inspect(clean, plugins), "secret").status() == RuleResult.Status.PASS,
            "一个不含敏感信息的包应通过检查");

        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(WRAPPER + "project/README.md",
            bytes("# 示例\n\n部署说明提到 AWS key：AKIAIOSFODNN7EXAMPLE\n"));
        entries.put(WRAPPER + "project/config/.env",
            bytes("OPENAI_API_KEY=" + FAKE_OPENAI + "\nDB_PASSWORD=supersecretpass\n"));
        entries.put(WRAPPER + "project/keys/id_rsa", bytes("私钥占位内容\n"));
        entries.put(WRAPPER + "project/docs/成员信息.txt",
            bytes("姓名 张三\n身份证号 110101199001011234\n手机号 13800138000\n"));
        Path dirty = zip(work.resolve("secrets.zip"), entries);

        RuleResult result = status(inspect(dirty, plugins), "secret");
        require(result.status() == RuleResult.Status.ISSUE, "含敏感信息的包应标记为有问题");

        List<Finding> findings = result.findings();
        require(findings.stream().anyMatch(finding ->
                finding.path().equals("project/README.md") && finding.line() == 3),
            "AWS 密钥应定位到精确行号");
        require(findings.stream().anyMatch(finding ->
                finding.path().equals("project/config/.env") && finding.line() == 1),
            "OpenAI 密钥应定位到精确行号");
        require(findings.stream().anyMatch(finding ->
                finding.path().equals("project/keys/id_rsa") && finding.line() == 0),
            "私钥文件名应被标记");
        require(findings.stream().anyMatch(finding ->
                finding.path().equals("project/docs/成员信息.txt") && finding.line() == 2),
            "身份证号应定位到精确行号");
        require(findings.stream().anyMatch(finding ->
                finding.path().equals("project/docs/成员信息.txt") && finding.line() == 3),
            "手机号应定位到精确行号");
        String visible = findings.stream()
            .map(finding -> finding.message() + finding.path() + finding.line()
                + finding.detail() + finding.suggestion())
            .reduce("", String::concat);
        require(!visible.contains(FAKE_OPENAI), "报告不得回显密钥明文");
        require(!visible.contains("supersecretpass"), "报告不得回显口令明文");
        require(!visible.contains("110101199001011234"), "报告不得回显身份证号明文");
        require(!visible.contains("13800138000"), "报告不得回显手机号明文");

        Path placeholders = zip(work.resolve("placeholders.zip"), Map.of(
            WRAPPER + "project/README.md",
            bytes("# 示例\n\npassword=your-password，token=${TOKEN}\n")));
        require(status(inspect(placeholders, plugins), "secret").status() == RuleResult.Status.PASS,
            "占位符和变量引用不应误报为敏感信息");

        System.out.println("Secret rule checks passed.");
    }

    private static Inspection inspect(Path zip, Path plugins) throws IOException {
        return InspectionEngine.inspect(zip, plugins, Options.defaults());
    }

    private static RuleResult status(Inspection inspection, String id) {
        return inspection.results().stream().filter(result -> result.id().equals(id)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing check " + id));
    }

    private static Path zip(Path path, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry metadata = new ZipEntry(entry.getKey());
                metadata.setTime(1_700_000_000_000L);
                zip.putNextEntry(metadata);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return path;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String explanation) {
        if (!condition) {
            throw new AssertionError(explanation);
        }
    }
}
