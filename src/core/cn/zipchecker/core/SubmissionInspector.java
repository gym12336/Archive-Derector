package cn.zipchecker.core;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import cn.zipchecker.core.SubmissionManifest.Material;
import cn.zipchecker.core.SubmissionReport.Check;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Repair;
import cn.zipchecker.core.SubmissionReport.Status;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;

public final class SubmissionInspector {
    private static final String ZIP_CHECK = "ZIP 读取";
    private static final String MATERIAL_CHECK = "提交材料";
    private static final Set<String> TEXT_TYPES = Set.of(".md", ".txt", ".csv");
    private static final Set<String> MANIFEST_NAMES = Set.of(
            "材料清单", "提交材料清单", "提交清单", "manifest", "checklist", "materials", "submission-manifest");
    private static final Set<String> TOOL_DIRECTORIES = Set.of(".idea", ".vscode", "__pycache__", "__macosx");
    private static final Set<String> METADATA_FILES = Set.of(".ds_store", "thumbs.db", "desktop.ini");
    private static final int INDIVIDUAL_EXTRAS = 20;
    // 主界面（工作台）额外运行的插件；readme/release 仍只在 --classic 入口生效。
    private static final Set<String> WORKBENCH_PLUGIN_IDS = Set.of("secret", "portability");

    private SubmissionInspector() {
    }

    public static List<String> embeddedCandidates(Path archive) throws IOException {
        try (SubmissionZip zip = SubmissionZip.open(inputZip(archive))) {
            return zip.entries().keySet().stream()
                    .filter(SubmissionInspector::supportedManifest)
                    .sorted(Comparator.comparing((String path) -> !namedManifest(path)).thenComparing(path -> path))
                    .toList();
        }
    }

    public static SubmissionReport inspect(Path archive, ManifestInput input) throws IOException {
        return inspect(archive, input, null);
    }

    public static SubmissionReport inspect(Path archive, ManifestInput input, Path pluginDir) throws IOException {
        Objects.requireNonNull(input);
        Path path = inputZip(archive);
        String digest = SubmissionZip.sha256(path);
        String manifestSource;
        String prefix = "";
        Set<String> entryNames = Set.of();
        List<Check> checks = new ArrayList<>();
        List<Issue> issues = new ArrayList<>();
        try (SubmissionZip zip = SubmissionZip.open(path)) {
            ManifestText manifestText = readManifest(zip, input);
            manifestSource = manifestText.source();
            SubmissionManifest manifest = SubmissionManifest.parse(manifestText.content());
            boolean needsHashes = manifest.materials().values().stream()
                    .anyMatch(material -> !material.sha256().isEmpty());
            Map<String, String> hashes = zip.verifyContents(needsHashes);
            Set<String> entries = zip.entries().keySet();
            entryNames = Set.copyOf(entries);
            List<String> files = entries.stream().filter(entry -> !entry.endsWith("/")).sorted().toList();
            checks.add(new Check(ZIP_CHECK, Status.PASS,
                    "已读取 " + files.size() + " 个文件，并校验所有 ZIP 条目的内容。"));

            SubmissionLayout layout = SubmissionLayout.resolve(path, manifest, entries, files,
                    manifestText.embeddedEntry());
            prefix = layout.prefix();
            checks.add(layout.check());
            if (layout.issue() != null) {
                issues.add(layout.issue());
            }
            if (layout.ambiguous()) {
                checks.add(new Check(MATERIAL_CHECK, Status.INCOMPLETE, "先确定用于核对的外层目录。"));
            } else {
                checks.add(checkMaterials(manifest, layout.prefix(), entries, files, hashes,
                        manifestText.embeddedEntry(), issues));
            }
        }
        if (pluginDir != null && Files.isDirectory(pluginDir)) {
            appendPluginResults(path, pluginDir, prefix, entryNames, checks, issues);
        }
        if (!digest.equals(SubmissionZip.sha256(path))) {
            throw new IOException("检查期间 ZIP 已发生变化，请重新检查当前文件。");
        }
        return new SubmissionReport(path, digest, manifestSource, checks, issues);
    }

    private static void appendPluginResults(Path archive, Path pluginDir, String prefix,
                                            Set<String> entries, List<Check> checks, List<Issue> issues) {
        try (ZipArchive view = ZipArchive.open(archive)) {
            List<RuleResult> results = InspectionEngine.runPlugins(view, pluginDir, Options.defaults());
            for (RuleResult result : results) {
                if (!WORKBENCH_PLUGIN_IDS.contains(result.id())) {
                    continue; // 其他插件（structure/readme/release）保留在原入口。
                }
                checks.add(pluginCheck(result));
                if (result.status() == RuleResult.Status.PASS) {
                    continue; // 通过项只出状态，不产生待办。
                }
                for (Finding finding : result.findings()) {
                    issues.add(pluginIssue(finding, prefix, entries, result.id()));
                }
            }
        } catch (IOException unreadable) {
            // ZIP 已在材料检查阶段验证可读，这里再次打开失败则跳过插件结果。
        }
    }

    private static Check pluginCheck(RuleResult result) {
        SubmissionReport.Status status = switch (result.status()) {
            case PASS -> SubmissionReport.Status.PASS;
            case ISSUE -> SubmissionReport.Status.ISSUE;
            case WARNING -> SubmissionReport.Status.WARNING;
            case INCOMPLETE -> SubmissionReport.Status.INCOMPLETE;
        };
        String detail = switch (result.status()) {
            case PASS -> "未发现问题。";
            case INCOMPLETE -> "检查未完成，请核对插件及所需文件。";
            default -> "发现 " + result.findings().size() + " 个问题。";
        };
        return new Check(result.title(), status, detail);
    }

    private static Issue pluginIssue(Finding finding, String prefix, Set<String> entries, String source) {
        String path = finding.path();
        String fullPath = join(prefix, path);
        boolean mapped = path.isEmpty() || entries.contains(fullPath);
        if (!mapped) {
            fullPath = path; // 插件的相对路径无法和 ZIP 条目对应时，退回原路径并且不提供修复。
        }
        StringBuilder detail = new StringBuilder(finding.detail());
        if (!finding.suggestion().isBlank()) {
            if (detail.length() > 0) {
                detail.append(' ');
            }
            detail.append(finding.suggestion());
        }
        return new Issue(finding.message(), fullPath, detail.toString(),
                pluginRepair(finding.fix(), fullPath, prefix, mapped, entries), "", "", source);
    }

    private static SubmissionReport.Repair pluginRepair(Finding.Fix fix, String fullPath, String prefix,
                                                        boolean mapped, Set<String> entries) {
        if (fix == null || fullPath.isEmpty()) {
            return null;
        }
        if (fix.kind() == Finding.Fix.Kind.REMOVE) {
            return entries.contains(fullPath)
                    ? new SubmissionReport.Repair(Map.of(), Set.of(fullPath)) : null;
        }
        String target = mapped ? join(prefix, fix.targetPath()) : fix.targetPath();
        if (target.equals(fullPath) || entries.contains(target)) {
            return null;
        }
        return new SubmissionReport.Repair(Map.of(fullPath, target), Set.of());
    }

    private static String join(String prefix, String path) {
        String base = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
        return base.isEmpty() ? path : base + "/" + path;
    }

    private static Path inputZip(Path archive) throws IOException {
        Objects.requireNonNull(archive);
        Path path = archive.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path) || !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("请选择一个存在的 ZIP 文件。");
        }
        return path;
    }

    private static ManifestText readManifest(SubmissionZip zip, ManifestInput input) throws IOException {
        return switch (input.kind()) {
            case TEXT -> new ManifestText(input.text(), "粘贴的材料清单", "");
            case FILE -> externalManifest(input.file());
            case EMBEDDED -> embeddedManifest(zip, input.entry());
        };
    }

    private static ManifestText externalManifest(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path) || !supportedManifest(path.getFileName().toString())) {
            throw new IOException("请选择 UTF-8 编码的 TXT、Markdown 或 CSV 清单文件。");
        }
        try (InputStream stream = Files.newInputStream(path)) {
            return new ManifestText(SubmissionManifest.readUtf8(stream, "材料清单"), path.toString(), "");
        }
    }

    private static ManifestText embeddedManifest(SubmissionZip zip, String requested) throws IOException {
        String path = requested.strip();
        if (path.isEmpty()) {
            List<String> candidates = zip.entries().keySet().stream().filter(SubmissionInspector::namedManifest)
                    .sorted().toList();
            if (candidates.size() != 1) {
                String detail = candidates.isEmpty()
                        ? "包内没有找到常用名称的清单。请从包内列表手动选择，或提供外部清单。"
                        : "包内发现多份清单，请从列表选择本次要使用的一份。";
                throw new IOException(detail);
            }
            path = candidates.get(0);
        }
        ZipEntry entry = zip.entries().get(path);
        if (entry == null || !supportedManifest(path)) {
            throw new IOException("ZIP 中找不到选中的文本清单，请重新选择。");
        }
        try (InputStream stream = zip.open(entry)) {
            return new ManifestText(SubmissionManifest.readUtf8(stream, "包内材料清单"), path, path);
        }
    }

    private static boolean supportedManifest(String path) {
        String name = baseName(path).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return !path.endsWith("/") && dot >= 0 && TEXT_TYPES.contains(name.substring(dot));
    }

    private static boolean namedManifest(String path) {
        if (!supportedManifest(path)) {
            return false;
        }
        String name = baseName(path).toLowerCase(Locale.ROOT);
        return MANIFEST_NAMES.contains(name.substring(0, name.lastIndexOf('.')));
    }

    private record ManifestText(String content, String source, String embeddedEntry) {
    }

    private static Check checkMaterials(SubmissionManifest manifest, String prefix, Set<String> entries,
                                        List<String> files, Map<String, String> hashes, String embeddedEntry,
                                        List<Issue> issues) {
        int currentIssues = issues.size();
        Set<String> fileSet = new HashSet<>(files);
        Set<String> folders = foldersWithFiles(files);
        Map<String, List<String>> caseVariants = indexBy(files, path -> path.toLowerCase(Locale.ROOT));
        Map<String, List<String>> nameVariants = indexBy(files, path -> baseName(path).toLowerCase(Locale.ROOT));
        Map<String, List<String>> shaVariants = indexBy(hashes.keySet(), hashes::get);
        Map<String, Long> expectedHashes = new HashMap<>();
        Set<String> wanted = new HashSet<>();
        Set<String> allowedFolders = new HashSet<>();
        Set<String> protectedPaths = new HashSet<>();
        for (Material material : manifest.materials().values()) {
            String destination = prefix + material.path();
            if (material.directory()) {
                allowedFolders.add(destination);
            } else {
                wanted.add(destination.toLowerCase(Locale.ROOT));
                if (!material.sha256().isEmpty()) {
                    expectedHashes.merge(material.sha256(), 1L, Long::sum);
                }
            }
        }
        protectedPaths.add(embeddedEntry);

        int requiredCount = 0;
        for (Material material : manifest.materials().values()) {
            if (material.required()) {
                requiredCount++;
            }
            String expected = prefix + material.path();
            if (material.directory()) {
                if (material.required() && !folders.contains(expected)) {
                    issues.add(directoryFinding(expected, entries, folders, protectedPaths));
                }
                continue;
            }
            if (fileSet.contains(expected)) {
                if (!material.sha256().isEmpty() && !material.sha256().equals(hashes.get(expected))) {
                    List<String> byHash = shaVariants.getOrDefault(material.sha256(), List.of());
                    protectedPaths.addAll(byHash);
                    if (expected.equals(embeddedEntry)) {
                        issues.add(new Issue("包内清单记录了自身的摘要", expected,
                                "请从清单中移除清单本身的 SHA-256 记录，再重新打包。", null, "", ""));
                        continue;
                    }
                    String candidate = repairCandidate(material, expected, List.of(), byHash, wanted,
                            expectedHashes, embeddedEntry);
                    Repair replace = candidate.isEmpty() ? null : new Repair(Map.of(candidate, expected),
                            Set.of(expected));
                    boolean canReplace = replace != null && SubmissionLayout.canApply(entries, replace);
                    String detail = canReplace
                            ? "当前文件的 SHA-256 不同，可用核对一致的「" + candidate + "」替换。"
                            : "文件已在规定位置，但 SHA-256 与清单不同。请选择清单对应的原文件替换。";
                    issues.add(new Issue("文件内容与清单不一致", expected,
                            detail, canReplace ? replace : null,
                            canSupplement(entries, expected) ? expected : "", material.sha256()));
                }
                continue;
            }
            if (!material.required()) {
                continue;
            }

            List<String> folded = caseVariants.getOrDefault(expected.toLowerCase(Locale.ROOT), List.of());
            List<String> byName = nameVariants.getOrDefault(baseName(expected).toLowerCase(Locale.ROOT), List.of());
            List<String> byHash = material.sha256().isEmpty()
                    ? List.of() : shaVariants.getOrDefault(material.sha256(), List.of());
            List<String> similar = similarNames(expected, files);
            protectedPaths.addAll(folded);
            protectedPaths.addAll(byName);
            protectedPaths.addAll(byHash);
            protectedPaths.addAll(similar);

            String candidate = repairCandidate(material, expected, folded, byHash, wanted, expectedHashes,
                    embeddedEntry);
            Repair repair = candidate.isEmpty() ? null : new Repair(Map.of(candidate, expected), Set.of());
            if (repair != null && SubmissionLayout.canApply(entries, repair)) {
                String evidence = material.sha256().isEmpty()
                        ? "发现唯一仅大小写不同的路径「" + candidate + "」。"
                        : "清单的 SHA-256 与「" + candidate + "」一致。";
                issues.add(new Issue("材料路径需要调整", expected, evidence + "可以移动或改名到规定位置。",
                        repair, "", material.sha256()));
                continue;
            }

            Set<String> suspects = new LinkedHashSet<>(byHash);
            suspects.addAll(folded);
            suspects.addAll(byName);
            suspects.addAll(similar);
            String detail = suspects.isEmpty()
                    ? "未找到可确认的材料，请选择原文件补入。"
                    : "请核对可能对应的包内文件：" + listPaths(new ArrayList<>(suspects)) + "。";
            String supplement = canSupplement(entries, expected) ? expected : "";
            if (supplement.isEmpty()) {
                detail += "规定路径存在同名或目录冲突，请先整理原材料。";
            }
            issues.add(new Issue(suspects.isEmpty() ? "缺少必交文件" : "规定路径缺少材料，需确认候选",
                    expected, detail, null, supplement, material.sha256()));
        }

        int requiredIssues = issues.size() - currentIssues;
        int extras = addExtras(prefix, manifest.materials().keySet(), allowedFolders, entries, files,
                protectedPaths, issues);
        String detail = "已核对 " + requiredCount + " 个必交项目。";
        if (requiredIssues > 0) {
            detail += "有 " + requiredIssues + " 个材料问题。";
        }
        if (extras > 0) {
            detail += "有 " + extras + " 个包内文件未列入清单，需确认是否保留。";
        }
        Status status = requiredIssues > 0 ? Status.ISSUE : extras > 0 ? Status.WARNING : Status.PASS;
        return new Check(MATERIAL_CHECK, status, detail);
    }

    private static Issue directoryFinding(String expected, Set<String> entries, Set<String> folders,
                                          Set<String> protectedPaths) {
        List<String> candidates = folders.stream().filter(expected::equalsIgnoreCase).sorted().toList();
        if (candidates.size() == 1) {
            String source = candidates.get(0);
            Map<String, String> moves = new LinkedHashMap<>();
            for (String path : entries) {
                if (path.startsWith(source)) {
                    moves.put(path, expected + path.substring(source.length()));
                    protectedPaths.add(path);
                }
            }
            Repair repair = new Repair(moves, Set.of());
            if (SubmissionLayout.canApply(entries, repair)) {
                return new Issue("材料目录名称需要调整", expected,
                        "唯一仅大小写不同的目录是「" + source + "」。", repair, "", "");
            }
        }
        String supplement = canSupplement(entries, expected) ? expected : "";
        String detail = supplement.isEmpty()
                ? "规定目录存在路径冲突，请整理原材料后重新打包。"
                : "该目录应包含实际文件，请选择要补交的本地目录。";
        return new Issue("缺少必交目录", expected, detail, null, supplement, "");
    }

    private static String repairCandidate(Material material, String expected, List<String> folded,
                                          List<String> byHash, Set<String> wanted, Map<String, Long> expectedHashes,
                                          String embeddedEntry) {
        if (!material.sha256().isEmpty()) {
            if (byHash.size() != 1 || expectedHashes.getOrDefault(material.sha256(), 0L) != 1) {
                return "";
            }
            String path = byHash.get(0);
            boolean claimed = wanted.contains(path.toLowerCase(Locale.ROOT)) && !path.equalsIgnoreCase(expected);
            return path.equals(embeddedEntry) || claimed ? "" : path;
        }
        return folded.size() == 1 && !folded.get(0).equals(embeddedEntry) ? folded.get(0) : "";
    }

    private static Set<String> foldersWithFiles(List<String> files) {
        Set<String> folders = new HashSet<>();
        for (String path : files) {
            for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
                folders.add(path.substring(0, slash + 1));
            }
        }
        return folders;
    }

    private static Map<String, List<String>> indexBy(Iterable<String> paths,
                                                      java.util.function.Function<String, String> key) {
        Map<String, List<String>> result = new HashMap<>();
        for (String path : paths) {
            result.computeIfAbsent(key.apply(path), ignored -> new ArrayList<>()).add(path);
        }
        return result;
    }

    private static boolean canSupplement(Set<String> entries, String destination) {
        Set<String> candidates = new LinkedHashSet<>(entries);
        candidates.add(destination);
        try {
            SubmissionRepair.validateTarget(destination, destination.endsWith("/"));
            SubmissionRepair.validateCollisions(candidates, Set.of(), List.of(destination));
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }

    private static List<String> similarNames(String expected, List<String> files) {
        String name = baseName(expected).toLowerCase(Locale.ROOT);
        String extension = extension(name);
        String stem = flatStem(name);
        if (extension.isEmpty() || stem.length() < 4) {
            return List.of();
        }
        return files.stream().filter(path -> {
            String candidate = baseName(path).toLowerCase(Locale.ROOT);
            String candidateStem = flatStem(candidate);
            return !candidate.equals(name) && extension(candidate).equals(extension) && candidateStem.length() >= 4
                    && (candidateStem.startsWith(stem) || stem.startsWith(candidateStem));
        }).limit(8).toList();
    }

    private static String flatStem(String name) {
        return name.substring(0, name.length() - extension(name).length()).replaceAll("[\\s_.-]+", "");
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot);
    }

    private static int addExtras(String prefix, Set<String> listed, Set<String> allowedFolders,
                                 Set<String> entries, List<String> files, Set<String> protectedPaths,
                                 List<Issue> issues) {
        Map<String, Set<String>> cleanup = new LinkedHashMap<>();
        List<String> other = new ArrayList<>();
        int extras = 0;
        for (String path : files) {
            if (protectedPaths.contains(path) || path.startsWith(prefix)
                    && listed.contains(path.substring(prefix.length()))) {
                continue;
            }
            String group = cleanupGroup(path);
            if (!group.isEmpty() && !isListedDirectoryContents(path, allowedFolders, group)) {
                cleanup.computeIfAbsent(group, ignored -> new LinkedHashSet<>()).add(path);
                extras++;
            } else if (!isListedDirectoryContents(path, allowedFolders, "")) {
                other.add(path);
                extras++;
            }
        }
        cleanup.forEach((group, removals) -> addCleanupIssue(group, removals, entries, files, issues));
        if (other.size() > INDIVIDUAL_EXTRAS) {
            issues.add(new Issue("有多份材料未列入清单", "",
                    "共 " + other.size() + " 个文件待核对。例如：" + listPaths(other) + "。",
                    null, "", ""));
        } else {
            for (String path : other) {
                issues.add(new Issue("文件未列入清单", path, "如果确认无需提交，可以从修复版 ZIP 移除。",
                        new Repair(Map.of(), Set.of(path)), "", ""));
            }
        }
        return extras;
    }

    private static void addCleanupIssue(String group, Set<String> removals, Set<String> entries,
                                        List<String> files, List<Issue> issues) {
        if (group.endsWith("/")) {
            for (String entry : entries) {
                if (entry.endsWith("/") && entry.startsWith(group)
                        && files.stream().noneMatch(path -> path.startsWith(entry) && !removals.contains(path))) {
                    removals.add(entry);
                }
            }
        }
        issues.add(new Issue("发现临时或工具文件", group, "确认无需提交后，可移除这组文件。",
                new Repair(Map.of(), removals), "", ""));
    }

    private static boolean isListedDirectoryContents(String path, Set<String> allowedFolders, String group) {
        for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
            String directory = path.substring(0, slash + 1);
            if (directory.startsWith(group) && allowedFolders.contains(directory)) {
                return true;
            }
        }
        return false;
    }

    static String cleanupGroup(String path) {
        for (int start = 0, slash; (slash = path.indexOf('/', start)) >= 0; start = slash + 1) {
            String segment = path.substring(start, slash).toLowerCase(Locale.ROOT);
            if (segment.equals(".git")) {
                return "";
            }
            if (TOOL_DIRECTORIES.contains(segment)) {
                return path.substring(0, slash + 1);
            }
        }
        return METADATA_FILES.contains(baseName(path).toLowerCase(Locale.ROOT)) ? path : "";
    }

    private static String listPaths(List<String> paths) {
        String selected = String.join("、", paths.stream().limit(6).toList());
        return paths.size() > 6 ? selected + " 等 " + paths.size() + " 项" : selected;
    }

    private static String baseName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}

