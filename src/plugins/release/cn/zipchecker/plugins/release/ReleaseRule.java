package cn.zipchecker.plugins.release;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReleaseRule implements CheckRule {
    private static final String RELEASE_DIRECTORY = "release/";
    private static final String RECORD_PATH = RELEASE_DIRECTORY + "RELEASE.md";
    private static final Pattern FIELD = Pattern.compile(
        "^\\s*(?:[-*+]\\s+)?(?:\\*\\*)?"
            + "(artifact|制品(?:文件(?:名)?|路径)?|发行(?:物|文件)|sha-?256)"
            + "(?:\\*\\*)?\\s*[:=：]\\s*(?:\\*\\*)?\\s*(.+?)\\s*$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern HASH = Pattern.compile("[0-9A-Fa-f]{64}");

    @Override
    public String id() {
        return "release";
    }

    @Override
    public String title() {
        return "发行文件核对";
    }

    @Override
    public RuleResult check(ArchiveView archive, Options options) throws IOException {
        ReleaseRecord record = readRecord(archive);
        if (!options.artifactEntry().isEmpty() || options.referenceFile() != null) {
            return compareReference(archive, options, record);
        }
        if (record.issue() != null) {
            return result(RuleResult.Status.INCOMPLETE, List.of(record.issue()));
        }
        if (!archive.contains(record.artifact())) {
            return result(RuleResult.Status.ISSUE, List.of(missingArtifact(record.artifact())));
        }
        String actual;
        try (InputStream packed = archive.open(record.artifact())) {
            actual = sha256(packed);
        }
        if (!record.hash().equals(actual)) {
            return result(RuleResult.Status.ISSUE, List.of(recordMismatch(record.artifact(), record.hash(), actual)));
        }
        return result(RuleResult.Status.PASS, List.of(
            new Finding("发行文件与发布记录一致", record.artifact(), 0,
                "根据 " + RECORD_PATH + " 中的 SHA-256 核对通过。", "")
        ));
    }

    private RuleResult compareReference(ArchiveView archive, Options options, ReleaseRecord record) throws IOException {
        String path = artifactPath(options.artifactEntry());
        Path reference = options.referenceFile();
        if (path.isEmpty() || reference == null || !Files.isRegularFile(reference)) {
            return result(RuleResult.Status.INCOMPLETE, List.of(
                new Finding("请选择核对所需的两个文件", RECORD_PATH, 0,
                    "需要选择作业包里的发行文件和电脑上已经运行验收的参考文件。",
                    "在窗口中重新选择，再开始核对。")
            ));
        }
        if (!archive.contains(path)) {
            return result(RuleResult.Status.ISSUE, List.of(missingArtifact(path)));
        }

        String actual;
        String expected;
        try (InputStream packed = archive.open(path); InputStream local = Files.newInputStream(reference)) {
            actual = sha256(packed);
            expected = sha256(local);
        }
        String source = "本地参考文件 " + reference.getFileName() + "。";
        List<Finding> findings = new ArrayList<>();
        RuleResult.Status status = RuleResult.Status.PASS;
        if (expected.equals(actual)) {
            findings.add(new Finding("文件内容匹配", path, 0, "核对依据为" + source, ""));
        } else {
            findings.add(new Finding("包内文件与参考文件不一致", path, 0, "核对依据为" + source,
                "请用本次实际验收通过的文件替换包内制品，再重新打包。"));
            status = RuleResult.Status.ISSUE;
        }
        if (record.issue() != null || !record.artifact().equals(path)) {
            if (record.issue() != null) {
                findings.add(record.issue());
            } else {
                findings.add(recordIssue("发布记录指向 " + record.artifact() + "，与本次手动选择的文件不同。"));
            }
            if (status == RuleResult.Status.PASS) {
                status = RuleResult.Status.INCOMPLETE;
            }
        } else if (!record.hash().equals(actual)) {
            findings.add(recordMismatch(path, record.hash(), actual));
            status = RuleResult.Status.ISSUE;
        }
        return result(status, findings);
    }

    private static ReleaseRecord readRecord(ArchiveView archive) {
        if (!archive.contains(RECORD_PATH)) {
            return new ReleaseRecord("", "", recordIssue("包内缺少发布说明。"));
        }
        String contents;
        try {
            contents = archive.readText(RECORD_PATH);
        } catch (IOException unreadable) {
            return new ReleaseRecord("", "", recordIssue("发布说明无法读取，请检查文件编码和压缩包是否完整。"));
        }
        String fileName = "";
        String hash = "";
        for (String line : contents.lines().toList()) {
            Matcher field = FIELD.matcher(line);
            if (!field.matches()) {
                continue;
            }
            String key = field.group(1).toLowerCase(Locale.ROOT);
            String value = trimFormatting(field.group(2));
            if (key.startsWith("sha")) {
                if (!hash.isEmpty() && !hash.equalsIgnoreCase(value)) {
                    return new ReleaseRecord("", "", recordIssue("找到多项不同的 SHA-256，无法确定要使用哪一个。"));
                }
                hash = value;
            } else {
                if (!fileName.isEmpty() && !fileName.equals(value)) {
                    return new ReleaseRecord("", "", recordIssue("发布说明中有多项发行文件，无法明确对应。"));
                }
                fileName = value;
            }
        }
        String path = artifactPath(fileName);
        if (path.isEmpty()) {
            return new ReleaseRecord("", "", recordIssue("未找到有效的制品文件名或相对路径。"));
        }
        if (!HASH.matcher(hash).matches()) {
            return new ReleaseRecord("", "", recordIssue("未找到有效的 SHA-256，应为 64 位十六进制字符。"));
        }
        return new ReleaseRecord(path, hash.toLowerCase(Locale.ROOT), null);
    }

    private static String trimFormatting(String input) {
        String value = input.strip();
        if (value.length() >= 2 && value.startsWith("`") && value.endsWith("`")) {
            return value.substring(1, value.length() - 1).strip();
        }
        return value;
    }

    private static String artifactPath(String name) {
        String path = name.strip().replace('\\', '/');
        if (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.isEmpty() || path.indexOf(':') >= 0 || path.indexOf(0) >= 0
                || Arrays.stream(path.split("/", -1))
                    .anyMatch(part -> part.isBlank() || part.equals(".") || part.equals(".."))) {
            return "";
        }
        if (!path.startsWith(RELEASE_DIRECTORY)) {
            path = RELEASE_DIRECTORY + path;
        }
        return path.equalsIgnoreCase(RECORD_PATH) ? "" : path;
    }

    private static String sha256(InputStream file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("Java runtime does not provide SHA-256", missing);
        }
        try (DigestOutputStream output = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
            file.transferTo(output);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Finding recordIssue(String detail) {
        return new Finding("发布记录待核对", RECORD_PATH, 0, detail,
            "请填写 artifact=发行文件名 和 sha256=对应摘要，或选择已验收的本地文件进行比对。");
    }

    private static Finding missingArtifact(String path) {
        return new Finding("包内找不到发行文件", path, 0,
            "此文件应在作业包的 release/ 目录中。",
            "请核对文件名和归档位置，补入本次验收通过的文件。");
    }

    private static Finding recordMismatch(String path, String expected, String actual) {
        return new Finding("发行文件与发布记录不一致", path, 0,
            "记录的 SHA-256 为 " + expected + "，包内文件实际为 " + actual + "。",
            "请核对本次验收通过的发行文件和发布说明，再重新打包。");
    }

    private RuleResult result(RuleResult.Status status, List<Finding> findings) {
        return new RuleResult(id(), title(), status, findings);
    }

    private record ReleaseRecord(String artifact, String hash, Finding issue) { }
}
