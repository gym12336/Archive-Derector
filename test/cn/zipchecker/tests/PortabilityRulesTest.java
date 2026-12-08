package cn.zipchecker.tests;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Finding.Fix;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.Inspection;
import cn.zipchecker.core.InspectionEngine;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 逐条规则覆盖：非法字符、长度边界、深度边界、不可见字符、macOS 元数据、
 * 保留设备名变体、三向冲突、排序与状态聚合、没有把握时不给自动修复。
 */
public final class PortabilityRulesTest {
    public static void main(String[] args) throws Exception {
        Path plugins = Path.of(args[0]);
        Path work = Files.createTempDirectory("portability-rules-test");
        try {
            illegalCharacters(plugins, work);
            lengthBoundaries(plugins, work);
            depthBoundaries(plugins, work);
            invisibleCharacters(plugins, work);
            macosMetadata(plugins, work);
            reservedVariants(plugins, work);
            collisionTargets(plugins, work);
            orderingAndStatus(plugins, work);
            noAutomaticFixForHeuristics(plugins, work);
        } finally {
            delete(work);
        }
        System.out.println("Portability rule coverage checks passed.");
    }

    private static void illegalCharacters(Path plugins, Path work) throws IOException {
        String colon = "project/评分:说明.txt";
        String question = "project/a?b.txt";
        String control = "project/ctrl\u0001name.txt";
        RuleResult result = portability(zip(work.resolve("illegal.zip"), entries(
                colon, "a", question, "b", control, "c", "project/ok.md", "d")), plugins);
        require(result.status() == RuleResult.Status.ISSUE, "illegal characters must be an issue: " + result);
        require(paths(result).containsAll(List.of(colon, question, control)),
                "every illegal name must be reported: " + result);
        for (String path : List.of(colon, question, control)) {
            List<Finding> findings = forPath(result, path);
            require(findings.size() == 1, "one finding per path: " + findings);
            require(findings.get(0).fix() == null, "illegal characters get no automatic fix: " + findings);
            require(findings.get(0).line() == 0, "name findings use line 0: " + findings);
        }
        String text = visible(result);
        require(text.contains("U+003A") && text.contains("U+003F") && text.contains("U+0001"),
                "detail must show the offending code point: " + text);
        require(forPath(result, "project/ok.md").isEmpty(), "a clean path must not be reported: " + result);
    }

    private static void lengthBoundaries(Path plugins, Path work) throws IOException {
        String segment200 = "a".repeat(196) + ".txt";
        String segment201 = "a".repeat(197) + ".txt";
        String cjk199 = "长".repeat(65) + ".txt";
        String cjk202 = "长".repeat(66) + ".txt";
        String directory = "d".repeat(100);
        String sub = "e".repeat(100);
        String total240 = directory + "/" + sub + "/" + "f".repeat(38);
        String total241 = directory + "/" + sub + "/" + "f".repeat(39);
        RuleResult result = portability(zip(work.resolve("length.zip"), entries(
                "project/docs/" + segment200, "ok",
                "project/docs/" + segment201, "long",
                "project/docs/" + cjk199, "ok",
                "project/docs/" + cjk202, "long",
                total240, "edge",
                total241, "over")), plugins);
        require(result.status() == RuleResult.Status.WARNING, "length limits are warnings: " + result);
        require(forPath(result, "project/docs/" + segment200).isEmpty(), "a 200-byte segment is allowed: " + result);
        require(forPath(result, "project/docs/" + segment201).size() == 1, "a 201-byte segment must warn: " + result);
        require(forPath(result, "project/docs/" + cjk199).isEmpty(), "a 199-byte CJK segment is allowed: " + result);
        require(forPath(result, "project/docs/" + cjk202).size() == 1, "a 202-byte CJK segment must warn: " + result);
        require(forPath(result, total240).isEmpty(), "a 240-character path is allowed: " + result);
        require(forPath(result, total241).size() == 1, "a 241-character path must warn: " + result);
        require(forPath(result, total241).get(0).fix() == null, "length findings get no automatic fix: " + result);
    }

    private static void depthBoundaries(Path plugins, Path work) throws IOException {
        String depth8 = "a/b/c/d/e/f/g/h.txt";
        String depth9 = "a/b/c/d/e/f/g/h/i.txt";
        RuleResult result = portability(zip(work.resolve("depth.zip"), entries(
                depth8, "8", depth9, "9")), plugins);
        require(result.status() == RuleResult.Status.WARNING, "depth limits are warnings: " + result);
        require(forPath(result, depth8).isEmpty(), "8 levels are allowed: " + result);
        require(forPath(result, depth9).size() == 1, "9 levels must warn: " + result);
        require(forPath(result, depth9).get(0).fix() == null, "depth findings get no automatic fix: " + result);
    }

    private static void invisibleCharacters(Path plugins, Path work) throws IOException {
        String zeroWidth = "project/docs/记录\u200B.txt";
        String bidi = "project/docs/bidi\u202E.txt";
        String bom = "project/docs/bom\uFEFF.txt";
        RuleResult result = portability(zip(work.resolve("invisible.zip"), entries(
                zeroWidth, "zw", bidi, "bidi", bom, "bom")), plugins);
        require(result.status() == RuleResult.Status.WARNING, "invisible characters are warnings: " + result);
        for (String path : List.of(zeroWidth, bidi, bom)) {
            List<Finding> findings = forPath(result, path);
            require(findings.size() == 1, "one finding per invisible name: " + findings);
            require(findings.get(0).fix() == null, "invisible characters get no automatic fix: " + findings);
        }
        String text = visible(result);
        require(text.contains("U+200B") && text.contains("U+202E") && text.contains("U+FEFF"),
                "detail must show the invisible code point: " + text);
    }

    private static void macosMetadata(Path plugins, Path work) throws IOException {
        List<String> metadata = List.of(
                "__MACOSX/._README.md",
                "project/.DS_Store",
                "project/docs/._x",
                "project/docs/__MACOSX/y.txt");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (String path : metadata) {
            entries.put(path, bytes("x"));
        }
        RuleResult result = portability(zip(work.resolve("metadata.zip"), entries), plugins);
        require(result.status() == RuleResult.Status.WARNING, "macOS metadata is a warning: " + result);
        for (String path : metadata) {
            List<Finding> findings = forPath(result, path);
            require(findings.size() == 1, "one finding per metadata path: " + findings);
            require(findings.get(0).fix() != null && findings.get(0).fix().kind() == Fix.Kind.REMOVE,
                    "metadata must be removable: " + findings);
            require(findings.get(0).message().contains("macOS"), "metadata must name macOS: " + findings);
        }
        require(result.findings().size() == metadata.size(), "no extra findings expected: " + result);

        // .ds_store 也要识别（大小写不敏感），单独放一个包避免和 .DS_Store 组成大小写冲突。
        RuleResult lowerCase = portability(zip(work.resolve("ds-store-lower.zip"), entries(
                "project/.ds_store", "x")), plugins);
        require(lowerCase.status() == RuleResult.Status.WARNING, "lowercase .ds_store is metadata: " + lowerCase);
        require(lowerCase.findings().size() == 1
                        && lowerCase.findings().get(0).fix().kind() == Fix.Kind.REMOVE,
                "lowercase .ds_store must be removable: " + lowerCase);
    }

    private static void reservedVariants(Path plugins, Path work) throws IOException {
        List<String> reserved = List.of(
                "project/COM¹.txt",
                "project/LPT².log",
                "project/con.tar.gz",
                "project/docs/CON.",
                "project/CON ",
                "project/CONIN$.txt");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (String path : reserved) {
            entries.put(path, bytes("x"));
        }
        entries.put("project/console.txt", bytes("ok"));
        RuleResult result = portability(zip(work.resolve("reserved-variants.zip"), entries), plugins);
        require(result.status() == RuleResult.Status.ISSUE, "reserved device names are issues: " + result);
        for (String path : reserved) {
            require(forPath(result, path).stream().anyMatch(finding ->
                            finding.message().contains("保留设备名") && finding.fix() == null),
                    "reserved name must be reported without a fix: " + path + " in " + result);
        }
        require(forPath(result, "project/console.txt").isEmpty(),
                "a similar but legal name must not be reported: " + result);
        require(visible(result).contains("Windows"), "reserved names must name Windows: " + result);
    }

    private static void collisionTargets(Path plugins, Path work) throws IOException {
        RuleResult threeWay = portability(zip(work.resolve("case-three.zip"), entries(
                "README.md", "1", "ReadMe.md", "2", "readme.md", "3")), plugins);
        require(threeWay.status() == RuleResult.Status.ISSUE, "three-way case collision is an issue: " + threeWay);
        require(forPath(threeWay, "readme.md").get(0).fix() == null,
                "the canonical lowercase name must stay unchanged: " + threeWay);
        require(target(threeWay, "README.md").equals("readme (2).md"),
                "first twin must get the first free suffix: " + threeWay);
        require(target(threeWay, "ReadMe.md").equals("readme (3).md"),
                "second twin must get the next free suffix: " + threeWay);

        RuleResult normalized = portability(zip(work.resolve("unicode-mixed-case.zip"), entries(
                "CAFÉ.txt", "1", "cafe\u0301.txt", "2")), plugins);
        require(normalized.status() == RuleResult.Status.ISSUE,
                "mixed case + normalization collision is an issue: " + normalized);
        require(forPath(normalized, "CAFÉ.txt").get(0).fix() == null,
                "the NFC keeper must stay unchanged: " + normalized);
        require(target(normalized, "cafe\u0301.txt").equals("café (2).txt"),
                "the new name must not collide with the keeper ignoring case: " + normalized);

        RuleResult directory = portability(zip(work.resolve("case-directory.zip"), entries(
                "Docs/A.txt", "1", "docs/a.txt", "2")), plugins);
        require(directory.status() == RuleResult.Status.ISSUE,
                "case collision inside a directory is an issue: " + directory);
        require(target(directory, "Docs/A.txt").equals("docs/a (2).txt"),
                "directory case twin must be renamed uniquely: " + directory);
    }

    private static void orderingAndStatus(Path plugins, Path work) throws IOException {
        RuleResult samePath = portability(zip(work.resolve("same-path.zip"), entries(
                "project/CON.", "x")), plugins);
        List<Finding> both = forPath(samePath, "project/CON.");
        require(both.size() == 2, "reserved + trailing must both be reported: " + samePath);
        require(both.get(0).message().contains("保留设备名"),
                "reserved comes before trailing by rule order: " + both);
        require(both.get(1).message().contains("结尾"),
                "trailing comes after reserved by rule order: " + both);

        RuleResult order = portability(zip(work.resolve("path-order.zip"), entries(
                "readme.md", "1", "README.md", "2")), plugins);
        require(paths(order).equals(List.of("README.md", "readme.md")),
                "findings must be sorted by path: " + order);

        require(portability(zip(work.resolve("warning-only.zip"), entries(
                "project/终稿.", "x")), plugins).status() == RuleResult.Status.WARNING,
                "only warnings must aggregate to WARNING");
        require(portability(zip(work.resolve("issue-only.zip"), entries(
                "project/CON.txt", "x")), plugins).status() == RuleResult.Status.ISSUE,
                "an issue must aggregate to ISSUE");
        require(portability(zip(work.resolve("mixed.zip"), entries(
                "project/终稿.", "x", "project/CON.txt", "y")), plugins).status() == RuleResult.Status.ISSUE,
                "a warning plus an issue must aggregate to ISSUE");
    }

    private static void noAutomaticFixForHeuristics(Path plugins, Path work) throws IOException {
        RuleResult heuristic = portability(zip(work.resolve("heuristic.zip"), entries(
                "CON.txt", "a",
                "a?b.txt", "b",
                "a".repeat(201) + ".txt", "c",
                "a/b/c/d/e/f/g/h/i.txt", "d",
                "记录\u200B.txt", "e")), plugins);
        require(heuristic.findings().stream().allMatch(finding -> finding.fix() == null),
                "uncertain rules must not offer an automatic fix: " + heuristic);

        RuleResult metadata = portability(zip(work.resolve("metadata-only.zip"), entries(
                "__MACOSX/._x", "x")), plugins);
        require(metadata.findings().stream().allMatch(finding ->
                        finding.fix() != null && finding.fix().kind() == Fix.Kind.REMOVE),
                "metadata is the one heuristic that can be removed automatically: " + metadata);

        Map<String, byte[]> legacy = new LinkedHashMap<>();
        legacy.put("project/说明.txt", bytes("x"));
        RuleResult encoded = portability(zip(work.resolve("legacy.zip"), Charset.forName("GBK"), legacy), plugins);
        require(encoded.status() == RuleResult.Status.ISSUE, "legacy names must be an issue: " + encoded);
        require(encoded.findings().size() == 1 && encoded.findings().get(0).path().isEmpty(),
                "the encoding finding applies to the whole archive: " + encoded);
        require(encoded.findings().get(0).fix() == null, "encoding cannot be fixed automatically: " + encoded);
    }

    private static RuleResult portability(Path zip, Path plugins) throws IOException {
        Inspection inspection = InspectionEngine.inspect(zip, plugins, Options.defaults());
        return inspection.results().stream()
                .filter(result -> result.id().equals("portability"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing portability check: " + inspection.results()));
    }

    private static List<Finding> forPath(RuleResult result, String path) {
        return result.findings().stream().filter(finding -> finding.path().equals(path)).toList();
    }

    private static List<String> paths(RuleResult result) {
        return result.findings().stream().map(Finding::path).toList();
    }

    private static String target(RuleResult result, String path) {
        return forPath(result, path).stream()
                .filter(finding -> finding.fix() != null)
                .map(finding -> finding.fix().targetPath())
                .findFirst()
                .orElseThrow(() -> new AssertionError("No rename target for " + path + " in " + result));
    }

    private static String visible(RuleResult result) {
        StringBuilder text = new StringBuilder();
        for (Finding finding : result.findings()) {
            text.append(finding.message()).append(' ')
                    .append(finding.detail()).append(' ')
                    .append(finding.suggestion()).append('\n');
        }
        return text.toString();
    }

    private static Map<String, byte[]> entries(String... pairs) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            entries.put(pairs[index], bytes(pairs[index + 1]));
        }
        return entries;
    }

    private static Path zip(Path path, Map<String, byte[]> entries) throws IOException {
        return zip(path, StandardCharsets.UTF_8, entries);
    }

    private static Path zip(Path path, Charset charset, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path), charset)) {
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
