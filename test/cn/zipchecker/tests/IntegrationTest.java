package cn.zipchecker.tests;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.Inspection;
import cn.zipchecker.core.InspectionEngine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class IntegrationTest {
    private static final String ARTIFACT = "release/运行包.zip";
    private static final String WRAPPER = "03_示例项目/";

    public static void main(String[] args) throws Exception {
        Path plugins = Path.of(args[0]);
        Path work = Path.of(args[1]);
        byte[] current = artifact("已经验收的版本");
        byte[] old = artifact("上次构建的版本");
        Path broken = sample(work.resolve("example-issues.zip"), old, digest(current),
                "[设计说明](docs/design.docx)", true);
        Path fixed = sample(work.resolve("example-fixed.zip"), current, digest(current),
                "[设计说明](docs/DESIGN.docx)", true);

        Path disabled = Files.createDirectory(work.resolve("no-plugins"));
        Inspection basic = inspect(broken, disabled);
        require(basic.results().stream().map(RuleResult::id).toList().equals(List.of("structure")),
                "only the structure rule should run with no plugins");
        status(basic, "structure", RuleResult.Status.PASS);

        Inspection problems = inspect(broken, plugins);
        status(problems, "structure", RuleResult.Status.PASS);
        RuleResult links = status(problems, "readme", RuleResult.Status.ISSUE);
        require(links.findings().stream().anyMatch(finding ->
                finding.path().equals("project/README.md") && finding.line() == 4),
                "broken link should point to the exact README line");
        require(status(problems, "release", RuleResult.Status.ISSUE).findings().stream().anyMatch(
                finding -> finding.path().equals(ARTIFACT)), "digest mismatch should name the artifact");
        require(problems.artifacts().equals(List.of(ARTIFACT)), "artifact picker needs the exact internal path");

        Inspection complete = inspect(fixed, plugins);
        require(complete.results().size() == 5, "the complete release must run all five checks");
        for (String id : List.of("structure", "readme", "release", "secret", "portability")) {
            status(complete, id, RuleResult.Status.PASS);
        }

        Path imageLink = sample(work.resolve("ordinary-linked-image.zip"), current, digest(current),
                "![流程图](docs/flow.png)\n[![设计说明图标](docs/icon.png)](docs/missing.docx)", true);
        List<Finding> ordinaryLinks = status(inspect(imageLink, plugins), "readme", RuleResult.Status.ISSUE).findings();
        require(ordinaryLinks.size() == 1 && ordinaryLinks.get(0).line() == 5
                        && ordinaryLinks.get(0).suggestion().contains("docs/missing.docx"),
                "only the outer ordinary link should be checked");

        Path renamed = Files.copy(broken, work.resolve("需要复查 的作业.zip"));
        status(inspect(renamed, plugins), "readme", RuleResult.Status.ISSUE);
        Files.copy(fixed, renamed, StandardCopyOption.REPLACE_EXISTING);
        status(inspect(renamed, plugins), "readme", RuleResult.Status.PASS);
        status(inspect(renamed, plugins), "release", RuleResult.Status.PASS);

        Path missing = sample(work.resolve("missing.zip"), current, digest(current),
                "[设计说明](docs/DESIGN.docx)", false);
        require(status(inspect(missing, plugins), "structure", RuleResult.Status.ISSUE).findings().stream()
                .anyMatch(finding -> finding.path().equals("project/docs/DESIGN.docx")),
                "the structure check must identify the missing required file");

        Path unknownReference = sample(work.resolve("manual.zip"), current, "",
                "[设计说明](docs/DESIGN.docx)", true);
        Path reference = Files.write(work.resolve("参考 发行包.zip"), current);
        Inspection manual = InspectionEngine.inspect(unknownReference, plugins, new Options(ARTIFACT, reference));
        RuleResult manualResult = status(manual, "release", RuleResult.Status.INCOMPLETE);
        require(manualResult.findings().stream().anyMatch(finding -> visible(finding).contains("匹配")),
                "a manual match needs to be reported even if release notes remain incomplete");

        Path malformed = Files.writeString(work.resolve("invalid.zip"), "this is not a ZIP");
        try {
            inspect(malformed, plugins);
            throw new AssertionError("a broken archive must fail before running rules");
        } catch (IOException expected) {
            require(expected.getMessage() != null && !expected.getMessage().isBlank(),
                    "a broken archive needs a user-facing reason");
        }

        Path failingPlugins = Files.createDirectory(work.resolve("failing-plugins"));
        try (var entries = Files.list(plugins)) {
            for (Path jar : entries.toList()) {
                Files.copy(jar, failingPlugins.resolve(jar.getFileName()));
            }
        }
        Files.copy(work.resolve("fault.jar"), failingPlugins.resolve("fault.jar"));
        Inspection recovered = inspect(fixed, failingPlugins);
        status(recovered, "fault", RuleResult.Status.INCOMPLETE);
        status(recovered, "readme", RuleResult.Status.PASS);
        status(recovered, "release", RuleResult.Status.PASS);

        System.out.println("Integration checks passed: structure, independent JAR discovery, link location, "
                + "artifact identity, manual reference, same-path replacement, corrupt ZIP and rule failure.");
    }

    private static Inspection inspect(Path zip, Path plugins) throws IOException {
        return InspectionEngine.inspect(zip, plugins, Options.defaults());
    }

    private static RuleResult status(Inspection inspection, String id, RuleResult.Status expected) {
        RuleResult result = inspection.results().stream()
                .filter(rule -> rule.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing check " + id + " in " + inspection.results()));
        require(result.status() == expected, id + " expected " + expected + " but was " + result);
        return result;
    }

    private static String visible(Finding finding) {
        return finding.message() + " " + finding.detail() + " " + finding.suggestion();
    }

    private static Path sample(Path path, byte[] release, String hash, String readmeLines, boolean includeDesign)
            throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(WRAPPER + "project/.git/HEAD", bytes("ref: refs/heads/main\n"));
        entries.put(WRAPPER + "project/LICENSE", bytes("Synthetic example fixture\n"));
        entries.put(WRAPPER + "project/README.md",
                bytes("# 示例项目\n\n交卷前请核对文档和发行包。\n" + readmeLines + "\n"));
        if (includeDesign) {
            entries.put(WRAPPER + "project/docs/DESIGN.docx", designDocument());
        }
        entries.put(WRAPPER + "release/RELEASE.md",
                bytes("# 示例发布\n\nartifact=运行包.zip\nsha256=" + hash + "\n"));
        entries.put(WRAPPER + ARTIFACT, release);
        writeZip(Files.newOutputStream(path), entries);
        return path;
    }

    private static byte[] designDocument() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writeZip(output, Map.of(
                "[Content_Types].xml", bytes("""
                        <?xml version="1.0" encoding="UTF-8"?>
                        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                        </Types>
                        """),
                "_rels/.rels", bytes("""
                        <?xml version="1.0" encoding="UTF-8"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                        </Relationships>
                        """),
                "word/document.xml", bytes("""
                        <?xml version="1.0" encoding="UTF-8"?>
                        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                          <w:body><w:p><w:r><w:t>提交包体检器教学样例</w:t></w:r></w:p></w:body>
                        </w:document>
                        """)));
        return output.toByteArray();
    }

    private static byte[] artifact(String version) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writeZip(output, Map.of("版本.txt", bytes(version)));
        return output.toByteArray();
    }

    private static void writeZip(java.io.OutputStream output, Map<String, byte[]> entries) throws IOException {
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

    private static String digest(byte[] contents) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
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
