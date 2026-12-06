package cn.zipchecker.tests;

import cn.zipchecker.core.ManifestInput;
import cn.zipchecker.core.SubmissionInspector;
import cn.zipchecker.core.SubmissionRepair;
import cn.zipchecker.core.SubmissionReport;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class SubmissionWorkflowTest {
    private static final String ROOT = "03_示例项目/";
    private static final String MANIFEST = ROOT + "材料清单.txt";
    private static final String DESIGN = ROOT + "project/docs/设计说明.txt";
    private static final String OLD_DESIGN = ROOT + "project/docs/方案旧名.txt";
    private static final String LICENSE = ROOT + "project/LICENSE";
    private static final String IDE_FILE = ROOT + "project/.idea/workspace.xml";
    private static final byte[] DESIGN_CONTENTS = bytes("用于验证改名修复的设计说明。\n");

    private SubmissionWorkflowTest() {
    }

    public static void main(String[] args) throws Exception {
        Path work = Path.of(args[0]);
        String list = "根目录: 03_示例项目\nproject/README.md\nproject/LICENSE\n"
                + "project/docs/设计说明.txt | " + digest(DESIGN_CONTENTS) + "\n";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MANIFEST, bytes(list));
        entries.put(ROOT + "project/README.md", bytes("# 演示项目\n"));
        entries.put(OLD_DESIGN, DESIGN_CONTENTS);
        entries.put(IDE_FILE, bytes("<workspace />\n"));
        Path source = zip(work.resolve("manifest-example.zip"), entries);
        byte[] original = Files.readAllBytes(source);

        ManifestInput embedded = ManifestInput.embedded("");
        SubmissionReport report = SubmissionInspector.inspect(source, embedded);
        require(report.checks().size() == 3, "The basic workflow has three check groups");
        require(report.manifestSource().equals(MANIFEST), "Embedded manifest is selected by its actual path");
        require(SubmissionInspector.embeddedCandidates(source).contains(MANIFEST), "Manifest appears in the chooser");
        Issue rename = issue(report, item -> item.repair() != null
                && DESIGN.equals(item.repair().moves().get(OLD_DESIGN)));
        Issue supplement = issue(report, item -> item.supplementPath().equals(LICENSE));

        Path outside = work.resolve("材料清单.txt");
        Path license = work.resolve("LICENSE");
        Files.writeString(outside, list, StandardCharsets.UTF_8);
        Files.writeString(license, "练习样例许可证占位内容。\n", StandardCharsets.UTF_8);
        require(SubmissionInspector.inspect(source, ManifestInput.file(outside)).issues().containsAll(List.of(rename, supplement)),
                "File and embedded checklists identify the same required material issues");
        require(SubmissionInspector.inspect(source, ManifestInput.text(list)).issues().containsAll(List.of(rename, supplement)),
                "Pasted checklists identify the same required material issues");

        Path renamed = SubmissionRepair.export(report, rename, null, work.resolve("renamed.zip"));
        require(hasEntry(renamed, DESIGN) && !hasEntry(renamed, OLD_DESIGN), "Confirmed rename updates the output path");
        require(hasEntry(source, OLD_DESIGN) && !hasEntry(source, DESIGN), "Input is still available unchanged");
        expectFailure(() -> SubmissionRepair.export(report, rename, null, renamed), "Existing output is protected");
        expectFailure(() -> SubmissionRepair.export(report, rename, null, source), "Input path is protected");

        SubmissionReport afterRename = SubmissionInspector.inspect(renamed, embedded);
        Issue afterRenameMissing = issue(afterRename, item -> item.supplementPath().equals(LICENSE));
        Path supplied = SubmissionRepair.export(afterRename, afterRenameMissing, license, work.resolve("supplied.zip"));
        require(hasEntry(supplied, LICENSE), "The selected local file is added at the required path");
        require(!hasEntry(renamed, LICENSE), "Supplying a file keeps the reviewed revision intact");
        SubmissionReport afterSupply = SubmissionInspector.inspect(supplied, embedded);
        Issue extra = issue(afterSupply, item -> item.repair() != null && item.repair().removals().contains(IDE_FILE));
        Path clean = SubmissionRepair.export(afterSupply, extra, null, work.resolve("manifest-example-fixed.zip"));
        require(!hasEntry(clean, IDE_FILE) && hasEntry(supplied, IDE_FILE), "Removal applies to the new ZIP only");
        require(SubmissionInspector.inspect(clean, embedded).checks().stream().allMatch(check -> check.status() == Status.PASS),
                "A recheck of the exported ZIP sees all material and cleanup fixes");
        require(java.util.Arrays.equals(original, Files.readAllBytes(source)), "The original ZIP bytes are unchanged");

        changedSourceIsRejected(work, entries, report, supplement, license);
        uncertainMatchesAreNotMoved(work, entries, embedded);
        correctVersionCanReplaceMispackedVersion(work, entries, embedded);
        multipleChecklistsRequireSelection(work, entries);
        directoryRepairMovesManifest(work, entries);
        supplementDirectory(work, entries);
        damagedEntryIsRejected(work);
        expectFailure(() -> SubmissionInspector.inspect(license, embedded), "A non-ZIP is rejected");
        expectFailure(() -> SubmissionInspector.inspect(source, ManifestInput.text("")), "An empty checklist is rejected");
        System.out.println("Submission workflow assertions passed");
    }

    private static void correctVersionCanReplaceMispackedVersion(Path work, Map<String, byte[]> entries,
                                                                 ManifestInput manifest) throws IOException {
        Map<String, byte[]> wrongVersion = new LinkedHashMap<>(entries);
        wrongVersion.put(DESIGN, bytes("误放在规定位置的旧版内容。"));
        Path input = zip(work.resolve("wrong-version.zip"), wrongVersion);
        SubmissionReport report = SubmissionInspector.inspect(input, manifest);
        Issue replace = issue(report, item -> item.repair() != null
                && DESIGN.equals(item.repair().moves().get(OLD_DESIGN))
                && item.repair().removals().contains(DESIGN));
        Path repaired = SubmissionRepair.export(report, replace, null, work.resolve("correct-version.zip"));
        try (ZipFile result = new ZipFile(repaired.toFile());
             var design = result.getInputStream(result.getEntry(DESIGN))) {
            require(java.util.Arrays.equals(DESIGN_CONTENTS, design.readAllBytes()),
                    "The confirmed in-package source replaces the incorrectly packed version");
        }
    }

    private static void damagedEntryIsRejected(Path work) throws IOException {
        Path input = work.resolve("damaged-entry.zip");
        byte[] contents = bytes("unique-zip-test-data-7324");
        CRC32 crc = new CRC32();
        crc.update(contents);
        ZipEntry entry = new ZipEntry("README.md");
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(contents.length);
        entry.setCrc(crc.getValue());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(input))) {
            zip.putNextEntry(entry);
            zip.write(contents);
            zip.closeEntry();
        }
        byte[] archive = Files.readAllBytes(input);
        int contentOffset = new String(archive, StandardCharsets.ISO_8859_1)
                .indexOf(new String(contents, StandardCharsets.US_ASCII));
        require(contentOffset >= 0, "Stored test bytes are present in the ZIP");
        archive[contentOffset] ^= 1;
        Files.write(input, archive);
        expectFailure(() -> SubmissionInspector.inspect(input, ManifestInput.text("README.md")),
                "Opening the directory alone does not pass a damaged entry");
    }

    private static void multipleChecklistsRequireSelection(Path work, Map<String, byte[]> entries) throws IOException {
        Map<String, byte[]> additional = new LinkedHashMap<>(entries);
        String second = ROOT + "manifest.md";
        additional.put(second, bytes("根目录: 03_示例项目\nproject/README.md\n"));
        Path input = zip(work.resolve("multiple-checklists.zip"), additional);
        require(SubmissionInspector.embeddedCandidates(input).containsAll(List.of(MANIFEST, second)),
                "Both named checklists are selectable");
        expectFailure(() -> SubmissionInspector.inspect(input, ManifestInput.embedded("")),
                "A package with multiple named checklists needs an explicit choice");
        require(SubmissionInspector.inspect(input, ManifestInput.embedded(second)).manifestSource().equals(second),
                "An explicit selection is used without merging checklists");
    }

    private static void supplementDirectory(Path work, Map<String, byte[]> entries) throws IOException {
        Path input = zip(work.resolve("missing-directory.zip"), entries);
        ManifestInput manifest = ManifestInput.text("根目录: 03_示例项目\nproject/README.md\nproject/release/\n");
        SubmissionReport before = SubmissionInspector.inspect(input, manifest);
        String target = ROOT + "project/release/";
        Issue missing = issue(before, item -> item.supplementPath().equals(target));
        Path empty = Files.createDirectory(work.resolve("empty-release"));
        Path rejected = work.resolve("empty-directory.zip");
        expectFailure(() -> SubmissionRepair.export(before, missing, empty, rejected),
                "An empty folder cannot supply required materials");
        require(Files.notExists(rejected), "Rejected empty directories do not create an output");
        Path local = Files.createDirectory(work.resolve("local-release"));
        Path scripts = Files.createDirectory(local.resolve("scripts"));
        Files.writeString(scripts.resolve("run.txt"), "运行说明", StandardCharsets.UTF_8);
        Path output = SubmissionRepair.export(before, missing, local, work.resolve("with-directory.zip"));
        require(hasEntry(output, target + "scripts/run.txt"), "A local directory is added with its contents");
        require(SubmissionInspector.inspect(output, manifest).issues().stream()
                        .noneMatch(item -> item.supplementPath().equals(target)),
                "The directory is no longer missing in the recheck");
    }

    private static void directoryRepairMovesManifest(Path work, Map<String, byte[]> entries) throws IOException {
        Map<String, byte[]> nested = new LinkedHashMap<>();
        entries.forEach((path, contents) -> nested.put("多套的一层/" + path, contents));
        Path input = zip(work.resolve("nested.zip"), nested);
        SubmissionReport report = SubmissionInspector.inspect(input, ManifestInput.embedded(""));
        String nestedManifest = "多套的一层/" + MANIFEST;
        Issue layout = issue(report, item -> item.repair() != null
                && MANIFEST.equals(item.repair().moves().get(nestedManifest)));
        Path output = SubmissionRepair.export(report, layout, null, work.resolve("layout-repaired.zip"));
        SubmissionReport after = SubmissionInspector.inspect(output, ManifestInput.embedded(MANIFEST));
        require(hasEntry(output, MANIFEST) && !hasEntry(output, nestedManifest), "Layout fix moves the active embedded checklist");
        require(after.checks().get(1).status() == Status.PASS, "Rechecking the fixed layout passes its check");
    }

    private static void changedSourceIsRejected(Path work, Map<String, byte[]> entries, SubmissionReport report,
                                                Issue supplement, Path license) throws IOException {
        Path changed = zip(work.resolve("stale.zip"), entries);
        SubmissionReport snapshot = new SubmissionReport(changed, report.archiveSha256(), report.manifestSource(),
                report.checks(), report.issues());
        Map<String, byte[]> edited = new LinkedHashMap<>(entries);
        edited.put(ROOT + "project/README.md", bytes("# 更新后的说明\n"));
        zip(changed, edited);
        Path target = work.resolve("stale-output.zip");
        expectFailure(() -> SubmissionRepair.export(snapshot, supplement, license, target), "Obsolete reports cannot modify a newer archive");
        require(Files.notExists(target), "Failed exports leave no output");
    }

    private static void uncertainMatchesAreNotMoved(Path work, Map<String, byte[]> entries, ManifestInput manifest)
            throws IOException {
        Map<String, byte[]> ambiguous = new LinkedHashMap<>(entries);
        ambiguous.put(ROOT + "project/docs/设计备份.txt", DESIGN_CONTENTS);
        SubmissionReport report = SubmissionInspector.inspect(zip(work.resolve("ambiguous.zip"), ambiguous), manifest);
        Issue design = issue(report, item -> item.supplementPath().equals(DESIGN));
        require(design.repair() == null, "Matching copies are left for the user to disambiguate");
        Path wrongFile = work.resolve("not-design.txt");
        Files.writeString(wrongFile, "内容不符合清单摘要。", StandardCharsets.UTF_8);
        Path target = work.resolve("incorrect-supplement.zip");
        expectFailure(() -> SubmissionRepair.export(report, design, wrongFile, target), "A reference with the wrong digest is rejected");
        require(Files.notExists(target), "Invalid supplements leave no output");
    }

    private static Path zip(Path path, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return path;
    }

    private static boolean hasEntry(Path archive, String entry) throws IOException {
        try (ZipFile contents = new ZipFile(archive.toFile())) {
            return contents.getEntry(entry) != null;
        }
    }

    private static Issue issue(SubmissionReport report, Predicate<Issue> match) {
        List<Issue> matches = report.issues().stream().filter(match).toList();
        require(matches.size() == 1, "Expected exactly one matching issue in " + report.issues());
        return matches.get(0);
    }

    private static void expectFailure(IoAction action, String message) throws IOException {
        try {
            action.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    private static byte[] bytes(String contents) {
        return contents.getBytes(StandardCharsets.UTF_8);
    }

    private static String digest(byte[] contents) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
    }

    private static void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    @FunctionalInterface
    private interface IoAction {
        void run() throws IOException;
    }
}
