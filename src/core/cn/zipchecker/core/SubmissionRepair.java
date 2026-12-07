package cn.zipchecker.core;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class SubmissionRepair {
    private static final Pattern WINDOWS_DEVICE = Pattern.compile(
            "CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³]", Pattern.CASE_INSENSITIVE);

    private SubmissionRepair() {
    }

    public static Path export(SubmissionReport report, SubmissionReport.Issue issue,
                              Path replacement, Path destination) throws IOException {
        if (!report.issues().contains(issue)) {
            throw new IOException("请选择本次报告中的问题后再修复。");
        }
        SubmissionReport.Repair repair = issue.repair();
        String supplement = replacement == null ? "" : issue.supplementPath();
        if ((replacement == null && repair == null) || (replacement != null && supplement.isEmpty())) {
            throw new IOException("该问题没有可执行的修复操作。");
        }
        Path output = destination.toAbsolutePath().normalize();
        validateOutput(output, report.archive());
        Map<String, LocalEntry> additions = localEntries(replacement, supplement, output, report);

        Path staging = Files.createTempDirectory(output.getParent(), ".zipchecker-");
        Path snapshot = staging.resolve("source.zip");
        Path stagedOutput = staging.resolve("result.zip");
        try {
            snapshotSource(report, snapshot);
            try (SubmissionZip source = SubmissionZip.open(snapshot)) {
                Plan plan = plan(source.entries(), repair, additions, supplement);
                write(source, plan, stagedOutput, issue.expectedSha256());
                verifyWrittenArchive(stagedOutput, plan.entries().size() + plan.localEntries().size());
            }
            if (!SubmissionZip.sha256(report.archive()).equalsIgnoreCase(report.archiveSha256())) {
                throw changedSource();
            }
            try {
                Files.move(stagedOutput, output);
            } catch (FileAlreadyExistsException conflict) {
                throw new IOException("保存位置已有同名文件，请换一个 ZIP 文件名。", conflict);
            }
            return output;
        } finally {
            removeTemporary(stagedOutput);
            removeTemporary(snapshot);
            removeTemporary(staging);
        }
    }

    /**
     * 一次应用报告里所有可自动处理的问题，生成一个新 ZIP。
     */
    public static Path exportAll(SubmissionReport report, Path destination) throws IOException {
        return writeRepair(report, mergedRepair(report), destination);
    }

    /**
     * 合并报告里所有带 repair 的问题，返回一次性执行的修改计划。
     * 同一个文件出现互相矛盾的改动时直接拒绝，交回逐项预览。
     */
    public static SubmissionReport.Repair mergedRepair(SubmissionReport report) throws IOException {
        Map<String, String> moves = new LinkedHashMap<>();
        Set<String> removals = new LinkedHashSet<>();
        boolean fixable = false;
        for (SubmissionReport.Issue issue : report.issues()) {
            SubmissionReport.Repair repair = issue.repair();
            if (repair == null) {
                continue;
            }
            fixable = true;
            removals.addAll(repair.removals());
            for (Map.Entry<String, String> move : repair.moves().entrySet()) {
                String previous = moves.putIfAbsent(move.getKey(), move.getValue());
                if (previous != null && !previous.equals(move.getValue())) {
                    throw new IOException("多个问题要改动同一个文件，请逐项预览后再修复。 " + move.getKey());
                }
            }
        }
        if (!fixable) {
            throw new IOException("当前报告没有可自动处理的问题。");
        }
        // 同一个文件既被改名又被建议移除时保留改名：一键修复不主动删除可能还要的材料。
        removals.removeAll(moves.keySet());
        moves.entrySet().removeIf(move -> move.getKey().equals(move.getValue()));
        return new SubmissionReport.Repair(moves, removals);
    }

    private static Path writeRepair(SubmissionReport report, SubmissionReport.Repair repair, Path destination)
            throws IOException {
        Path output = destination.toAbsolutePath().normalize();
        validateOutput(output, report.archive());
        Path staging = Files.createTempDirectory(output.getParent(), ".zipchecker-");
        Path snapshot = staging.resolve("source.zip");
        Path stagedOutput = staging.resolve("result.zip");
        try {
            snapshotSource(report, snapshot);
            try (SubmissionZip source = SubmissionZip.open(snapshot)) {
                Plan plan = plan(source.entries(), repair, Map.of(), "");
                write(source, plan, stagedOutput, "");
                verifyWrittenArchive(stagedOutput, plan.entries().size());
            }
            if (!SubmissionZip.sha256(report.archive()).equalsIgnoreCase(report.archiveSha256())) {
                throw changedSource();
            }
            try {
                Files.move(stagedOutput, output);
            } catch (FileAlreadyExistsException conflict) {
                throw new IOException("保存位置已有同名文件，请换一个 ZIP 文件名。", conflict);
            }
            return output;
        } finally {
            removeTemporary(stagedOutput);
            removeTemporary(snapshot);
            removeTemporary(staging);
        }
    }

    private static void validateOutput(Path output, Path input) throws IOException {
        if (output.equals(input.toAbsolutePath().normalize()) || Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("保存位置已有同名文件，请换一个 ZIP 文件名。");
        }
        if (output.getParent() == null || !Files.isDirectory(output.getParent())
                || !output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("请在已有目录中指定一个以 .zip 结尾的保存路径。");
        }
    }

    private static void snapshotSource(SubmissionReport report, Path snapshot) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream source = new DigestInputStream(Files.newInputStream(report.archive()), digest)) {
            Files.copy(source, snapshot);
        }
        if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(report.archiveSha256())) {
            throw changedSource();
        }
    }

    private static IOException changedSource() {
        return new IOException("原 ZIP 在检查后已发生变化。请重新检查后再修复。");
    }

    private static void verifyWrittenArchive(Path archive, int expectedEntries) throws IOException {
        try (SubmissionZip written = SubmissionZip.open(archive)) {
            if (written.entries().size() != expectedEntries) {
                throw new IOException("重新打包后的文件数量不符，请重试。");
            }
        }
    }

    private static Plan plan(Map<String, ZipEntry> source, SubmissionReport.Repair repair,
                             Map<String, LocalEntry> additions, String supplement) throws IOException {
        boolean useRepair = additions.isEmpty() && repair != null;
        Map<String, String> moves = useRepair ? repair.moves() : Map.of();
        Set<String> removals = useRepair ? repair.removals() : Set.of();
        for (String path : moves.keySet()) {
            if (!source.containsKey(path) || removals.contains(path)) {
                throw new IOException("移动操作无法与包内条目对应。 " + path);
            }
        }
        for (String path : removals) {
            if (!source.containsKey(path)) {
                throw new IOException("移除操作无法与包内条目对应。 " + path);
            }
        }
        Map<String, ZipEntry> output = new LinkedHashMap<>();
        List<String> changed = new ArrayList<>();
        for (Map.Entry<String, ZipEntry> entry : source.entrySet()) {
            String original = entry.getKey();
            if (removals.contains(original) || (original.equals(supplement) && !supplement.endsWith("/"))) {
                continue;
            }
            String target = moves.getOrDefault(original, original);
            if (!target.equals(original)) {
                validateTarget(target, original.endsWith("/"));
                changed.add(target);
            }
            if (output.putIfAbsent(target, entry.getValue()) != null) {
                throw new IOException("修复后会产生重复的 ZIP 路径。 " + target);
            }
        }
        Map<String, LocalEntry> include = new LinkedHashMap<>();
        for (Map.Entry<String, LocalEntry> addition : additions.entrySet()) {
            String target = addition.getKey();
            boolean directory = addition.getValue().attributes().isDirectory();
            validateTarget(target, directory);
            if (output.containsKey(target)) {
                if (!directory) {
                    throw new IOException("补充目录与包内已有文件重名。 " + target);
                }
                continue;
            }
            include.put(target, addition.getValue());
            changed.add(target);
        }
        validateCollisions(output.keySet(), include.keySet(), changed);
        return new Plan(output, include);
    }

    static void validateTarget(String path, boolean directory) throws IOException {
        if (!path.equals(SubmissionZip.normalize(path, directory))) {
            throw new IOException("修复目标必须是规范的包内相对路径。 " + path);
        }
        for (String component : path.split("/")) {
            int dot = component.indexOf('.');
            String base = dot < 0 ? component : component.substring(0, dot);
            if (!component.equals(windowsPart(component))
                    || WINDOWS_DEVICE.matcher(base.stripTrailing()).matches()
                    || component.chars().anyMatch(value -> value < 32 || "<>:\"|?*".indexOf(value) >= 0)) {
                throw new IOException("目标名称无法在 Windows 上解压。 " + path);
            }
        }
    }

    static void validateCollisions(Set<String> output, Set<String> additions, List<String> changed)
            throws IOException {
        if (changed.isEmpty()) {
            return;
        }
        Map<String, NameUse> names = new HashMap<>();
        for (String path : output) {
            recordUses(names, path);
        }
        for (String path : additions) {
            recordUses(names, path);
        }
        for (String path : changed) {
            for (NameUse use : namesIn(path)) {
                if (names.get(use.key()).conflict()) {
                    throw new IOException("目标和包内其他路径会在 Windows 上发生冲突。 " + path);
                }
            }
        }
    }

    private static void recordUses(Map<String, NameUse> names, String path) {
        for (NameUse used : namesIn(path)) {
            names.merge(used.key(), used, NameUse::merge);
        }
    }

    private static List<NameUse> namesIn(String path) {
        List<NameUse> names = new ArrayList<>();
        StringBuilder original = new StringBuilder();
        StringBuilder key = new StringBuilder();
        String[] parts = path.split("/");
        for (int index = 0; index < parts.length; index++) {
            if (index > 0) {
                original.append('/');
                key.append('/');
            }
            original.append(parts[index]);
            key.append(windowsPart(parts[index]).toUpperCase(Locale.ROOT));
            boolean directory = index < parts.length - 1 || path.endsWith("/");
            names.add(new NameUse(key.toString(), original.toString(), directory, false));
        }
        return names;
    }

    private static String windowsPart(String part) {
        int length = part.length();
        while (length > 0 && (part.charAt(length - 1) == '.' || part.charAt(length - 1) == ' ')) {
            length--;
        }
        return part.substring(0, length);
    }

    private static Map<String, LocalEntry> localEntries(Path replacement, String target, Path output,
                                                        SubmissionReport report) throws IOException {
        if (replacement == null) {
            return Map.of();
        }
        Path absolute = replacement.toAbsolutePath().normalize();
        boolean directory = target.endsWith("/");
        validateTarget(target, directory);
        if (!directory) {
            BasicFileAttributes attributes = Files.readAttributes(absolute, BasicFileAttributes.class);
            if (!attributes.isRegularFile() || !Files.isReadable(absolute)) {
                throw new IOException("请选择一个可读取的文件。");
            }
            return Map.of(target, new LocalEntry(absolute, null, attributes));
        }
        if (!Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("请选择要补充的文件夹。");
        }
        Path root = absolute.toRealPath();
        if (report.archive().toRealPath().startsWith(root) || output.getParent().toRealPath().startsWith(root)) {
            throw new IOException("补充文件夹内包含待检 ZIP 或保存位置，请调整后重试。");
        }
        Map<String, LocalEntry> additions = new LinkedHashMap<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) throws IOException {
                String relative = root.relativize(path).toString().replace(File.separatorChar, '/');
                add(target + (relative.isEmpty() ? "" : relative + "/"), path, true);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                String relative = root.relativize(path).toString().replace(File.separatorChar, '/');
                add(target + relative, path, false);
                return FileVisitResult.CONTINUE;
            }

            private void add(String name, Path path, boolean expectedDirectory) throws IOException {
                // A Windows directory listing can report cached attributes for a recently updated folder.
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                checkLocalEntry(path, root, attributes);
                if (attributes.isDirectory() != expectedDirectory) {
                    throw new IOException("补充材料在读取时发生变化。请选择最终版本后重试。 " + path);
                }
                if (additions.putIfAbsent(name, new LocalEntry(path, root, attributes)) != null) {
                    throw new IOException("补充文件夹内有重复路径。 " + name);
                }
            }
        });
        if (additions.values().stream().noneMatch(entry -> entry.attributes().isRegularFile())) {
            throw new IOException("所选目录没有可补交的文件，请选择包含实际材料的目录。");
        }
        return additions;
    }

    private static void checkLocalEntry(Path path, Path root, BasicFileAttributes attributes) throws IOException {
        if ((!attributes.isRegularFile() && !attributes.isDirectory()) || !Files.isReadable(path)
                || !path.toRealPath().startsWith(root)) {
            throw new IOException("补充文件夹中存在链接、特殊文件或无法读取的条目。 " + path);
        }
    }

    private static void write(SubmissionZip source, Plan plan, Path output, String expectedHash) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)),
                StandardCharsets.UTF_8)) {
            zip.setComment(source.comment());
            for (Map.Entry<String, ZipEntry> entry : plan.entries().entrySet()) {
                zip.putNextEntry(copyEntry(entry.getValue(), entry.getKey()));
                try (InputStream input = source.open(entry.getValue())) {
                    input.transferTo(zip);
                }
                zip.closeEntry();
            }
            for (Map.Entry<String, LocalEntry> addition : plan.localEntries().entrySet()) {
                writeSupplement(zip, addition.getKey(), addition.getValue(), expectedHash);
            }
            for (LocalEntry local : plan.localEntries().values()) {
                if (local.attributes().isDirectory()) {
                    verifyLocalEntry(local);
                }
            }
        }
    }

    private static ZipEntry copyEntry(ZipEntry original, String name) {
        ZipEntry copy = original.getName().equals(name) ? new ZipEntry(original) : new ZipEntry(name);
        if (!original.getName().equals(name)) {
            if (original.getLastModifiedTime() != null) {
                copy.setLastModifiedTime(original.getLastModifiedTime());
            }
            if (original.getLastAccessTime() != null) {
                copy.setLastAccessTime(original.getLastAccessTime());
            }
            if (original.getCreationTime() != null) {
                copy.setCreationTime(original.getCreationTime());
            }
            copy.setComment(original.getComment());
            copy.setMethod(original.getMethod());
            copy.setSize(original.getSize());
            copy.setCrc(original.getCrc());
            copy.setCompressedSize(original.getCompressedSize());
        }
        // A recompressed entry will have a different compressed size.
        if (copy.getMethod() == ZipEntry.DEFLATED) {
            copy.setCompressedSize(-1);
        }
        return copy;
    }

    private static void writeSupplement(ZipOutputStream zip, String name, LocalEntry local, String expectedHash)
            throws IOException {
        verifyLocalEntry(local);
        ZipEntry entry = new ZipEntry(name);
        entry.setLastModifiedTime(local.attributes().lastModifiedTime());
        zip.putNextEntry(entry);
        if (local.attributes().isDirectory()) {
            zip.closeEntry();
            return;
        }
        MessageDigest digest = expectedHash.isEmpty() ? null : sha256();
        long bytes;
        try (InputStream input = local.root() == null ? Files.newInputStream(local.path())
                : Files.newInputStream(local.path(), LinkOption.NOFOLLOW_LINKS)) {
            bytes = digest == null ? input.transferTo(zip) : new DigestInputStream(input, digest).transferTo(zip);
        }
        zip.closeEntry();
        verifyLocalEntry(local);
        if (bytes != local.attributes().size()) {
            throw new IOException("补充文件在读取时发生变化。请选择最终版本后重试。");
        }
        if (digest != null && !HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expectedHash)) {
            throw new IOException("所选文件的 SHA-256 与材料清单不一致，请选择正确版本。");
        }
    }

    private static void verifyLocalEntry(LocalEntry local) throws IOException {
        BasicFileAttributes before = local.attributes();
        BasicFileAttributes after = local.root() == null ? Files.readAttributes(local.path(), BasicFileAttributes.class)
                : Files.readAttributes(local.path(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (local.root() != null) {
            checkLocalEntry(local.path(), local.root(), after);
        }
        if (before.isRegularFile() != after.isRegularFile() || before.isDirectory() != after.isDirectory()
                || before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !Objects.equals(before.fileKey(), after.fileKey())) {
            throw new IOException("补充材料在读取时发生变化。请选择最终版本后重试。 " + local.path());
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Java 运行环境缺少 SHA-256。", unavailable);
        }
    }

    private static void removeTemporary(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException cleanupFailure) {
            path.toFile().deleteOnExit();
        }
    }

    private record NameUse(String key, String spelling, boolean directory, boolean conflict) {
        private NameUse merge(NameUse other) {
            return new NameUse(key, spelling, directory,
                    conflict || directory != other.directory || !spelling.equals(other.spelling));
        }
    }

    private record LocalEntry(Path path, Path root, BasicFileAttributes attributes) { }

    private record Plan(Map<String, ZipEntry> entries, Map<String, LocalEntry> localEntries) { }
}
