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

public final class PortabilityTest {
    private static final String NFC_NAME = "caf\u00e9.txt";
    private static final String NFD_NAME = "cafe\u0301.txt";
    private static final String NFC_TWIN = "caf\u00e9 (2).txt";

    public static void main(String[] args) throws Exception {
        Path plugins = Path.of(args[0]);
        Path work = Files.createTempDirectory("portability-test");
        try {
            cleanPackage(plugins, work);
            caseCollision(plugins, work);
            reservedName(plugins, work);
            unicodeCollision(plugins, work);
            fileDirectoryConflict(plugins, work);
            warnings(plugins, work);
            legacyEncoding(plugins, work);
            findingLimit(plugins, work);
            stableOrder(plugins, work);
        } finally {
            delete(work);
        }
        System.out.println("Portability checks passed: clean package, case and Unicode collisions, "
            + "Windows reserved names, warnings, legacy encoding, finding limit and stable order.");
    }

    private static void cleanPackage(Path plugins, Path work) throws IOException {
        Path zip = zip(work.resolve("clean.zip"), Map.of(
            "project/README.md", bytes("# 示例项目\n"),
            "project/docs/说明.md", bytes("说明\n"),
            "release/RELEASE.md", bytes("# 发布\n")));
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.PASS, "a clean package should pass: " + result);
        require(result.findings().stream().allMatch(finding -> finding.fix() == null),
            "a passing note must not offer a fix: " + result);
    }

    private static void caseCollision(Path plugins, Path work) throws IOException {
        Path zip = zip(work.resolve("case.zip"), Map.of(
            "README.md", bytes("upper"),
            "readme.md", bytes("lower")));
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE, "case-only names must be an issue: " + result);
        require(paths(result).containsAll(List.of("README.md", "readme.md")),
            "both spellings must be reported: " + result);
        require(visible(result).contains("macOS"), "a case collision must name macOS: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals("readme.md")
                && finding.fix() == null),
            "the canonical lowercase name must stay unchanged: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals("README.md")
                && finding.fix() != null && finding.fix().kind() == Fix.Kind.RENAME
                && finding.fix().targetPath().equals("readme (2).md")),
            "a case collision must carry a unique rename fix: " + result);
    }

    private static void reservedName(Path plugins, Path work) throws IOException {
        Path zip = zip(work.resolve("reserved.zip"), Map.of(
            "CON.txt", bytes("upper"),
            "docs/aux.md", bytes("lower"),
            "CONIN$.txt", bytes("console"),
            "docs/COM1.log", bytes("device")));
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE, "reserved device names must be an issue: " + result);
        require(paths(result).containsAll(List.of("CON.txt", "docs/aux.md", "CONIN$.txt", "docs/COM1.log")),
            "every segment needs the reserved-name check: " + result);
        require(visible(result).contains("Windows"), "a reserved name must name Windows: " + result);
    }

    private static void fileDirectoryConflict(Path plugins, Path work) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("project/docs/log", bytes("file"));
        entries.put("project/docs/log/记录.txt", bytes("nested"));
        Path zip = zip(work.resolve("file-directory.zip"), entries);
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE,
            "a file used as a directory must be an issue: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals("project/docs/log")
                && finding.fix() != null && finding.fix().kind() == Fix.Kind.RENAME
                && finding.fix().targetPath().equals("project/docs/log (2)")),
            "the conflicting file must carry a unique rename fix: " + result);
    }

    private static void unicodeCollision(Path plugins, Path work) throws IOException {
        Path zip = zip(work.resolve("unicode.zip"), Map.of(
            NFC_NAME, bytes("nfc"),
            NFD_NAME, bytes("nfd")));
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE, "NFC/NFD twins must be an issue: " + result);
        require(paths(result).containsAll(List.of(NFC_NAME, NFD_NAME)),
            "both Unicode spellings must be reported: " + result);
        require(visible(result).contains("macOS"), "a Unicode collision must name macOS: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals(NFC_NAME)
                && finding.fix() == null),
            "the NFC spelling must stay unchanged: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals(NFD_NAME)
                && finding.fix() != null && finding.fix().kind() == Fix.Kind.RENAME
                && finding.fix().targetPath().equals(NFC_TWIN)),
            "the NFD twin must be renamed uniquely: " + result);
    }

    private static void warnings(Path plugins, Path work) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("终稿.", bytes("dot"));
        entries.put("a/b/c/d/e/f/g/h/i.txt", bytes("deep"));
        entries.put("__MACOSX/._遗留.txt", bytes("metadata"));
        Path zip = zip(work.resolve("warnings.zip"), entries);
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.WARNING, "only warnings here: " + result);
        require(paths(result).containsAll(entries.keySet()),
            "each risky name needs a finding: " + result);
        require(result.findings().size() == 3, "one finding per risky path: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals("__MACOSX/._遗留.txt")
                && finding.fix() != null && finding.fix().kind() == Fix.Kind.REMOVE),
            "macOS metadata must carry a remove fix: " + result);
        require(result.findings().stream().anyMatch(finding -> finding.path().equals("终稿.")
                && finding.fix() != null && finding.fix().kind() == Fix.Kind.RENAME
                && finding.fix().targetPath().equals("终稿")),
            "a trailing dot must be trimmed by renaming: " + result);
    }

    private static void legacyEncoding(Path plugins, Path work) throws IOException {
        Path zip = zip(work.resolve("legacy-encoding.zip"), Charset.forName("GBK"), Map.of(
            "project/说明.txt", bytes("legacy")));
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE,
            "a legacy-encoded name must be an issue: " + result);
        require(visible(result).contains("UTF-8") && visible(result).contains("macOS"),
            "the encoding issue must name UTF-8 and macOS: " + result);
        require(paths(result).equals(List.of("")),
            "the encoding issue applies to the whole archive: " + result);
    }

    private static void findingLimit(Path plugins, Path work) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int index = 0; index < 120; index++) {
            entries.put(String.format("bulk/file%03d.txt", index), bytes("lower"));
            entries.put(String.format("bulk/FILE%03d.txt", index), bytes("upper"));
        }
        Path zip = zip(work.resolve("limit.zip"), entries);
        RuleResult result = portability(zip, plugins);
        require(result.status() == RuleResult.Status.ISSUE, "collisions must stay an issue: " + result);
        require(result.findings().size() == 101, "at most 100 findings plus one summary: " + result.findings().size());
        List<Finding> summaries = result.findings().stream().filter(finding -> finding.path().isEmpty()).toList();
        require(summaries.size() == 1, "exactly one summary is needed: " + result);
        require(summaries.get(0).detail().contains("还有 140 条") && summaries.get(0).detail().contains("共 240 条"),
            "the summary must count the hidden findings: " + summaries.get(0));
    }

    private static void stableOrder(Path plugins, Path work) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("z/终稿.", bytes("dot"));
        entries.put("README.md", bytes("upper"));
        entries.put("readme.md", bytes("lower"));
        entries.put("CON.txt", bytes("reserved"));
        Path zip = zip(work.resolve("order.zip"), entries);
        List<String> first = signatures(portability(zip, plugins));
        List<String> second = signatures(portability(zip, plugins));
        require(!first.isEmpty(), "the sample must produce findings");
        require(first.equals(second), "repeated runs must keep the same order: " + first + " vs " + second);
    }

    private static RuleResult portability(Path zip, Path plugins) throws IOException {
        Inspection inspection = InspectionEngine.inspect(zip, plugins, Options.defaults());
        return inspection.results().stream()
            .filter(result -> result.id().equals("portability"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing portability check in " + inspection.results()));
    }

    private static List<String> paths(RuleResult result) {
        return result.findings().stream().map(Finding::path).toList();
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

    private static List<String> signatures(RuleResult result) {
        return result.findings().stream()
            .map(finding -> finding.message() + "|" + finding.path() + "|" + finding.detail())
            .toList();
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
