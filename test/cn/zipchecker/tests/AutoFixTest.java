package cn.zipchecker.tests;

import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.Inspection;
import cn.zipchecker.core.InspectionEngine;
import cn.zipchecker.core.ManifestInput;
import cn.zipchecker.core.SubmissionInspector;
import cn.zipchecker.core.SubmissionReport;
import cn.zipchecker.core.SubmissionRepair;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class AutoFixTest {
    private static final String WRAPPER = "03_示例项目/";

    public static void main(String[] args) throws Exception {
        Path plugins = Path.of(args[0]);
        Path work = Files.createTempDirectory("autofix-test");
        try {
            Path zip = sample(work.resolve("demo.zip"));
            SubmissionReport report = SubmissionInspector.inspect(zip, ManifestInput.embedded(""), plugins);

            SubmissionReport.Repair caseFix = repair(report, WRAPPER + "project/docs/说明.MD", "大小写");
            require(caseFix != null && caseFix.moves()
                    .get(WRAPPER + "project/docs/说明.MD")
                    .equals(WRAPPER + "project/docs/说明 (2).md"),
                "case collision needs a unique rename: " + caseFix);
            require(repair(report, WRAPPER + "project/docs/说明.md", "大小写") == null,
                "the canonical keeper must stay unchanged");
            SubmissionReport.Repair trailing = repair(report, WRAPPER + "project/docs/终稿.", "结尾");
            require(trailing != null && trailing.moves()
                    .get(WRAPPER + "project/docs/终稿.")
                    .equals(WRAPPER + "project/docs/终稿"),
                "a trailing dot must be trimmed: " + trailing);
            SubmissionReport.Repair metadata = repair(report, WRAPPER + "project/docs/._README.md", "元数据");
            require(metadata != null && metadata.removals().contains(WRAPPER + "project/docs/._README.md"),
                "macOS metadata must be removed: " + metadata);

            Path fixed = SubmissionRepair.exportAll(report, work.resolve("fixed.zip"));
            try (ZipFile output = new ZipFile(fixed.toFile(), StandardCharsets.UTF_8)) {
                List<String> names = output.stream().map(ZipEntry::getName).toList();
                require(names.contains(WRAPPER + "project/docs/说明 (2).md"),
                    "the renamed twin is missing: " + names);
                require(names.contains(WRAPPER + "project/docs/说明.md"),
                    "the keeper must not be removed: " + names);
                require(names.contains(WRAPPER + "project/docs/终稿"), "the trimmed name is missing: " + names);
                require(!names.contains(WRAPPER + "project/docs/终稿."), "the old trailing name remains: " + names);
                require(!names.contains(WRAPPER + "project/docs/._README.md"),
                    "macOS metadata remains: " + names);
            }

            Inspection recheck = InspectionEngine.inspect(fixed, plugins, Options.defaults());
            RuleResult portability = recheck.results().stream()
                .filter(result -> result.id().equals("portability"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing portability check: " + recheck.results()));
            require(portability.status() == RuleResult.Status.PASS,
                "the fixed archive must pass the portability rule: " + portability);
            SubmissionReport afterFix = SubmissionInspector.inspect(fixed, ManifestInput.embedded(""), plugins);
            require(afterFix.issues().stream().noneMatch(issue -> issue.title().contains("未发现跨平台")),
                "a passing note must not become an issue: " + afterFix.issues());
            System.out.println("Auto-fix assertions passed");
        } finally {
            delete(work);
        }
    }

    private static SubmissionReport.Repair repair(SubmissionReport report, String path, String titlePart) {
        return report.issues().stream()
            .filter(issue -> issue.path().equals(path) && issue.title().contains(titlePart))
            .map(SubmissionReport.Issue::repair)
            .filter(repair -> repair != null)
            .findFirst()
            .orElse(null);
    }

    private static Path sample(Path path) throws IOException {
        byte[] artifact = zipBytes(Map.of("版本.txt", bytes("演示\n")));
        String hash = digest(artifact);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(WRAPPER + "project/.git/HEAD", bytes("ref: refs/heads/main\n"));
        entries.put(WRAPPER + "project/LICENSE", bytes("MIT\n"));
        entries.put(WRAPPER + "project/README.md", bytes("# 示例\n\n[设计说明](docs/DESIGN.docx)\n"));
        entries.put(WRAPPER + "project/docs/DESIGN.docx", bytes("docx"));
        entries.put(WRAPPER + "release/RELEASE.md", bytes("# 发布\n\nartifact=运行包.zip\nsha256=" + hash + "\n"));
        entries.put(WRAPPER + "release/运行包.zip", artifact);
        entries.put(WRAPPER + "project/docs/说明.md", bytes("正文"));
        entries.put(WRAPPER + "project/docs/说明.MD", bytes("大写"));
        entries.put(WRAPPER + "project/docs/终稿.", bytes("结尾点"));
        entries.put(WRAPPER + "project/docs/._README.md", bytes("元数据"));
        String manifest = "根目录: 03_示例项目\n"
            + "project/README.md\n"
            + "project/LICENSE\n"
            + "project/docs/DESIGN.docx\n"
            + "project/.git/HEAD\n"
            + "release/RELEASE.md\n"
            + "release/运行包.zip\n"
            + "project/docs/说明.md\n"
            + "project/docs/终稿.\n"
            + "project/docs/._README.md\n"
            + "材料清单.txt\n";
        entries.put(WRAPPER + "材料清单.txt", manifest.getBytes(StandardCharsets.UTF_8));
        writeZip(path, entries);
        return path;
    }

    private static void writeZip(Path path, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry metadata = new ZipEntry(entry.getKey());
                metadata.setTime(1_700_000_000_000L);
                zip.putNextEntry(metadata);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
    }

    private static byte[] zipBytes(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writeZip(output, entries);
        return output.toByteArray();
    }

    private static void writeZip(ByteArrayOutputStream output, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry metadata = new ZipEntry(entry.getKey());
                metadata.setTime(1_700_000_000_000L);
                zip.putNextEntry(metadata);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
    }

    private static String digest(byte[] contents) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new IOException("Java runtime does not provide SHA-256", missing);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String explanation) {
        if (!condition) {
            throw new AssertionError(explanation);
        }
    }

    private static void delete(Path root) throws IOException {
        if (Files.notExists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
