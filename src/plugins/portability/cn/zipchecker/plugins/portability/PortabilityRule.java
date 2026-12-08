package cn.zipchecker.plugins.portability;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Finding.Fix;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * 跨平台解压兼容检查。
 *
 * <p>只读取归档中的文件名，不读取文件内容，也不改动归档。检查范围是同一份 ZIP 在 Windows、macOS
 * 和 Linux 上解压时可能出现的覆盖、失败或多余文件。
 *
 * <p>内部先构造结构化的 {@link Issue}，最后再映射成公开的 {@link Finding}。每条问题按把握程度附带
 * {@link Fix}（改名或移除），供后续的自动修正流程使用。
 */
//常量区
public final class PortabilityRule implements CheckRule {
    private static final String ID = "portability";
    private static final String TITLE = "跨平台解压兼容";

    private static final String CASE_COLLISION = "PATH_CASE_COLLISION";
    private static final String UNICODE_COLLISION = "PATH_UNICODE_COLLISION";
    private static final String FILE_DIRECTORY_CONFLICT = "PATH_FILE_DIRECTORY_CONFLICT";
    private static final String WINDOWS_RESERVED = "PATH_WINDOWS_RESERVED";
    private static final String WINDOWS_ILLEGAL_CHAR = "PATH_WINDOWS_ILLEGAL_CHAR";
    private static final String TRAILING_DOT_OR_SPACE = "PATH_TRAILING_DOT_OR_SPACE";
    private static final String TOO_LONG = "PATH_TOO_LONG";
    private static final String TOO_DEEP = "PATH_TOO_DEEP";
    private static final String INVISIBLE_CHAR = "PATH_INVISIBLE_CHAR";
    private static final String MACOS_METADATA = "PATH_MACOS_METADATA";
    private static final String LEGACY_NAME_ENCODING = "PATH_LEGACY_NAME_ENCODING";
    private static final List<String> RULE_ORDER = List.of(
        LEGACY_NAME_ENCODING, FILE_DIRECTORY_CONFLICT, CASE_COLLISION, UNICODE_COLLISION,
        WINDOWS_RESERVED, WINDOWS_ILLEGAL_CHAR, TRAILING_DOT_OR_SPACE, TOO_LONG, TOO_DEEP,
        INVISIBLE_CHAR, MACOS_METADATA);

    private static final int MAX_FINDINGS_PER_RULE = 100;
    private static final int MAX_SEGMENT_BYTES = 200;
    private static final int MAX_PATH_CHARACTERS = 240;
    private static final int MAX_DEPTH = 8;
    private static final int ABBREVIATE_AT = 40;

    /** Windows 文件名中不允许出现的字符。 */
    private static final String WINDOWS_ILLEGAL = "<>:\"|?*";
    private static final Pattern WINDOWS_DEVICE_NAME = Pattern.compile(
        "con|prn|aux|nul|conin\\$|conout\\$|com[1-9¹²³]|lpt[1-9¹²³]", Pattern.CASE_INSENSITIVE);
    private static final String MACOS_METADATA_DIRECTORY = "__MACOSX";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return TITLE;
    }

    //主流程，取排序后的路径 → 逐个检测器收集 Issue → 算总状态 → 转成 Finding 返回
    @Override
    public RuleResult check(ArchiveView archive, Options options) {
        List<String> paths = archive.files().stream().sorted().toList();
        List<Issue> issues = new ArrayList<>();
        Set<String> taken = new LinkedHashSet<>();
        for (String path : paths) {
            taken.add(path);
            taken.add(occupiedKey(path));
        }
        issues.addAll(legacyNameEncoding(archive));
        issues.addAll(fileDirectoryConflicts(paths, taken));
        issues.addAll(caseCollisions(paths, taken));
        issues.addAll(unicodeCollisions(paths, taken));
        issues.addAll(windowsDeviceNames(paths));
        issues.addAll(windowsIllegalCharacters(paths));
        issues.addAll(windowsTrailingCharacters(paths, taken));
        issues.addAll(overlongPaths(paths));
        issues.addAll(deepPaths(paths));
        issues.addAll(invisibleCharacters(paths));
        issues.addAll(macosMetadata(paths));
        return new RuleResult(ID, TITLE, status(issues), findings(issues));
    }
    //把多条 Issue 聚合成一个总状态
    private static RuleResult.Status status(List<Issue> issues) {
        RuleResult.Status status = RuleResult.Status.PASS;
        for (Issue issue : issues) {
            if (issue.severity() == Severity.ISSUE) {
                return RuleResult.Status.ISSUE;
            }
            status = RuleResult.Status.WARNING;
        }
        return status;
    }
    //排序、每类截到 100 条、把内部 Issue 转成公开 Finding。
    private static List<Finding> findings(List<Issue> issues) {
        if (issues.isEmpty()) {
            return List.of(new Finding("未发现跨平台解压风险", "", 0,
                "已按大小写、Unicode 归一化、Windows 保留名与字符、路径长度与层级、"
                    + "不可见字符、macOS 元数据和文件名编码检查文件名。",
                ""));
        }
        List<Issue> ordered = new ArrayList<>(issues);
        ordered.sort(Comparator.comparing(Issue::path)
            .thenComparingInt(issue -> RULE_ORDER.indexOf(issue.ruleId())));
        List<Finding> findings = new ArrayList<>();
        Map<String, Integer> shown = new LinkedHashMap<>();
        Map<String, Integer> omitted = new LinkedHashMap<>();
        for (Issue issue : ordered) {
            int count = shown.getOrDefault(issue.ruleId(), 0);
            if (count < MAX_FINDINGS_PER_RULE) {
                shown.put(issue.ruleId(), count + 1);
                findings.add(render(issue));
            } else {
                omitted.merge(issue.ruleId(), 1, Integer::sum);
            }
        }
        for (String ruleId : RULE_ORDER) {
            int hidden = omitted.getOrDefault(ruleId, 0);
            if (hidden > 0) {
                int total = shown.getOrDefault(ruleId, 0) + hidden;
                findings.add(new Finding("同类问题未全部列出", "", 0,
                    "「" + ruleLabel(ruleId) + "」还有 " + hidden + " 条未列出，共 " + total + " 条。",
                    "先处理已列出的条目，修正后重新打包复查。"));
            }
        }
        return List.copyOf(findings);
    }

    private static Finding render(Issue issue) {
        return new Finding(issue.message(), issue.path(), 0, issue.detail(), issue.suggestion(),
            issue.fix());
    }

    private static String ruleLabel(String ruleId) {
        return switch (ruleId) {
            case CASE_COLLISION -> "路径仅大小写不同";
            case UNICODE_COLLISION -> "Unicode 归一化后重名";
            case FILE_DIRECTORY_CONFLICT -> "同名文件与目录";
            case WINDOWS_RESERVED -> "Windows 保留设备名";
            case WINDOWS_ILLEGAL_CHAR -> "Windows 不允许的字符";
            case TRAILING_DOT_OR_SPACE -> "路径段以点或空格结尾";
            case TOO_LONG -> "路径过长";
            case TOO_DEEP -> "目录层级过深";
            case INVISIBLE_CHAR -> "不可见字符";
            case MACOS_METADATA -> "macOS 元数据文件";
            case LEGACY_NAME_ENCODING -> "文件名编码不是 UTF-8";
            default -> ruleId;
        };
    }

    /** 文件名不是 UTF-8：macOS 会把 GBK 等遗留编码解压成乱码。 */
    private static List<Issue> legacyNameEncoding(ArchiveView archive) {
        if (!archive.legacyNameEncoding()) {
            return List.of();
        }
        return List.of(new Issue(LEGACY_NAME_ENCODING, Severity.ISSUE, "",
            "文件名不是 UTF-8 编码，macOS 解压后会显示乱码",
            "打开归档时 UTF-8 解码失败，已按 GB18030 回退读取文件名。"
                + "Windows 上通常正常，macOS 和部分 Linux 工具会显示乱码。",
            "重新打包时把文件名保存为 UTF-8，压缩软件里通常可以设置文件名编码。",
            null));
    }

    /** 同一路径既是文件、又被别的文件当作目录：所有系统解压到该目录时都会失败。 */
    private static List<Issue> fileDirectoryConflicts(List<String> paths, Set<String> taken) {
        Set<String> files = Set.copyOf(paths);
        Set<String> conflicts = new LinkedHashSet<>();
        for (String path : paths) {
            for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
                String directory = path.substring(0, slash);
                if (files.contains(directory)) {
                    conflicts.add(directory);
                }
            }
        }
        List<Issue> issues = new ArrayList<>();
        for (String file : conflicts) {
            issues.add(new Issue(FILE_DIRECTORY_CONFLICT, Severity.ISSUE, file,
                "同一名称既是文件又是目录，所有系统解压都会失败",
                "包内既有文件「" + file + "」，又有把它当目录使用的路径。",
                "把这个文件改名，再重新打包。",
                new Fix(Fix.Kind.RENAME, reserveTarget(file, taken))));
        }
        return issues;
    }

    /** 同一路径仅大小写不同：macOS 默认不区分大小写，Windows 也不区分。 */
    private static List<Issue> caseCollisions(List<String> paths, Set<String> taken) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String path : paths) {
            groups.computeIfAbsent(path.toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(path);
        }
        List<Issue> issues = new ArrayList<>();
        for (List<String> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            String keeper = canonicalKeeper(group, path -> path.toLowerCase(Locale.ROOT));
            for (String path : group) {
                Fix fix = path.equals(keeper) ? null
                    : new Fix(Fix.Kind.RENAME, reserveTarget(path.toLowerCase(Locale.ROOT), taken));
                issues.add(new Issue(CASE_COLLISION, Severity.ISSUE, path,
                    "路径仅大小写不同，macOS 与 Windows 解压时会互相覆盖",
                    "同一路径下还有 " + String.join("、", others(group, path)) + "，两者只差大小写。",
                    "保留一个文件，其余改成不重名的小写文件名后重新打包。",
                    fix));
            }
        }
        return issues;
    }

    /** Unicode 归一化后重名：macOS 的 HFS+/APFS 会把 NFD 和 NFC 视为同一个名字。 */
    private static List<Issue> unicodeCollisions(List<String> paths, Set<String> taken) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String path : paths) {
            String normalized = Normalizer.normalize(path, Normalizer.Form.NFC);
            groups.computeIfAbsent(normalized.toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(path);
        }
        List<Issue> issues = new ArrayList<>();
        for (List<String> group : groups.values()) {
            if (group.size() < 2
                    || group.stream().map(path -> path.toLowerCase(Locale.ROOT)).distinct().count() < 2) {
                // 只差大小写的情况由 PATH_CASE_COLLISION 报告，避免重复。
                continue;
            }
            String keeper = canonicalKeeper(group, path -> Normalizer.normalize(path, Normalizer.Form.NFC));
            for (String path : group) {
                Fix fix = path.equals(keeper) ? null
                    : new Fix(Fix.Kind.RENAME,
                        reserveTarget(Normalizer.normalize(path, Normalizer.Form.NFC), taken));
                issues.add(new Issue(UNICODE_COLLISION, Severity.ISSUE, path,
                    "路径经 Unicode 归一化后重名，macOS 解压时会互相覆盖",
                    "与 " + String.join("、", others(group, path)) + " 归一化后是同一个名字（NFC/NFD 混用）。",
                    "保留一个文件，其余改成不重名的 NFC 文件名后重新打包。",
                    fix));
            }
        }
        return issues;
    }

    /** CON、PRN、AUX、NUL、COM1-9、LPT1-9 不能作为 Windows 的文件名或目录名。 */
    private static List<Issue> windowsDeviceNames(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            for (String segment : segments(path)) {
                String name = deviceName(segment);
                if (name.isEmpty() || !WINDOWS_DEVICE_NAME.matcher(name).matches()) {
                    continue;
                }
                issues.add(new Issue(WINDOWS_RESERVED, Severity.ISSUE, path,
                    "文件名使用了 Windows 保留设备名，Windows 解压会失败",
                    "路径段「" + abbreviate(segment) + "」的设备名部分是 "
                        + name.toUpperCase(Locale.ROOT) + "。",
                    "给这个文件或文件夹改名，不要使用 CON、PRN、AUX、NUL、COM1-9、LPT1-9"
                        + "（含 CONIN$、CONOUT$），也不要用上标数字变体。",
                    null));
                break;
            }
        }
        return issues;
    }

    /** Windows 不允许 < > : " | ? * 和控制字符。 */
    private static List<Issue> windowsIllegalCharacters(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            String offending = "";
            char found = 0;
            for (String segment : segments(path)) {
                for (int index = 0; index < segment.length(); index++) {
                    char current = segment.charAt(index);
                    if (WINDOWS_ILLEGAL.indexOf(current) >= 0 || current < 0x20 || current == 0x7F) {
                        offending = segment;
                        found = current;
                        break;
                    }
                }
                if (found != 0) {
                    break;
                }
            }
            if (found == 0) {
                continue;
            }
            issues.add(new Issue(WINDOWS_ILLEGAL_CHAR, Severity.ISSUE, path,
                "路径含有 Windows 不允许的字符，Windows 解压会失败",
                "路径段「" + abbreviate(offending) + "」含有字符 " + describe(found) + "。",
                "删除或替换这些字符（< > : \" | ? * 和控制字符），再重新打包。",
                null));
        }
        return issues;
    }

    /** Windows 会忽略路径段结尾的点和空格，导致解压后改名或同名覆盖。 */
    private static List<Issue> windowsTrailingCharacters(List<String> paths, Set<String> taken) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            String offending = "";
            char found = 0;
            for (String segment : segments(path)) {
                char last = segment.charAt(segment.length() - 1);
                if (last == '.' || last == ' ') {
                    offending = segment;
                    found = last;
                    break;
                }
            }
            if (found == 0) {
                continue;
            }
            issues.add(new Issue(TRAILING_DOT_OR_SPACE, Severity.WARNING, path,
                "路径段以点或空格结尾，Windows 解压后可能被改名或丢失",
                "路径段「" + abbreviate(offending) + "」以「" + (found == ' ' ? "空格" : ".")
                    + "」结尾，Windows 会忽略这个结尾字符。",
                "删除路径段末尾的点和空格后重新打包。",
                trailingRename(path, taken)));
        }
        return issues;
    }

    /** 单段 UTF-8 超过 200 字节，或整个路径超过 240 个字符。 */
    private static List<Issue> overlongPaths(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            String longestSegment = "";
            int longestBytes = 0;
            for (String segment : segments(path)) {
                int bytes = segment.getBytes(StandardCharsets.UTF_8).length;
                if (bytes > longestBytes) {
                    longestBytes = bytes;
                    longestSegment = segment;
                }
            }
            boolean segmentTooLong = longestBytes > MAX_SEGMENT_BYTES;
            boolean pathTooLong = path.length() > MAX_PATH_CHARACTERS;
            if (!segmentTooLong && !pathTooLong) {
                continue;
            }
            StringBuilder detail = new StringBuilder();
            if (segmentTooLong) {
                detail.append("路径段「").append(abbreviate(longestSegment)).append("」占 ")
                    .append(longestBytes).append(" 字节，超过 ").append(MAX_SEGMENT_BYTES).append(" 字节。");
            }
            if (pathTooLong) {
                if (!detail.isEmpty()) {
                    detail.append(' ');
                }
                detail.append("整个路径有 ").append(path.length()).append(" 个字符，超过 ")
                    .append(MAX_PATH_CHARACTERS).append(" 个字符。");
            }
            issues.add(new Issue(TOO_LONG, Severity.WARNING, path,
                "路径过长，Windows 与 macOS 解压时可能失败",
                detail.toString(),
                "缩短文件名或目录名，把整个路径控制在 240 个字符以内。",
                null));
        }
        return issues;
    }

    /** 目录层级超过 8 层。 */
    private static List<Issue> deepPaths(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            int depth = segments(path).size();
            if (depth <= MAX_DEPTH) {
                continue;
            }
            issues.add(new Issue(TOO_DEEP, Severity.WARNING, path,
                "目录层级过深，Windows 解压时可能超出路径长度限制",
                "该路径有 " + depth + " 层，超过 " + MAX_DEPTH + " 层。",
                "合并或减少中间目录后重新打包。",
                null));
        }
        return issues;
    }

    /** 零宽字符、方向控制符和 BOM 会让文件名在不同系统上显示不同。 */
    private static List<Issue> invisibleCharacters(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            int found = path.codePoints().filter(PortabilityRule::isInvisible).findFirst().orElse(-1);
            if (found < 0) {
                continue;
            }
            issues.add(new Issue(INVISIBLE_CHAR, Severity.WARNING, path,
                "路径含有不可见字符，文件名在不同系统上可能显示不同",
                "路径中含有" + invisibleName(found) + String.format("（U+%04X）。", found),
                "删除零宽字符、方向控制符和 BOM 后重新打包。",
                null));
        }
        return issues;
    }

    /** __MACOSX 目录、.DS_Store 和 ._ 开头的资源分叉文件是 macOS 的压缩副产物。 */
    private static List<Issue> macosMetadata(List<String> paths) {
        List<Issue> issues = new ArrayList<>();
        for (String path : paths) {
            String name = lastSegment(path);
            boolean metadataDirectory = path.startsWith(MACOS_METADATA_DIRECTORY + "/")
                || path.contains("/" + MACOS_METADATA_DIRECTORY + "/");
            boolean finderMetadata = name.equalsIgnoreCase(".DS_Store");
            boolean appleDouble = name.startsWith("._") && name.length() > 2;
            if (!metadataDirectory && !finderMetadata && !appleDouble) {
                continue;
            }
            issues.add(new Issue(MACOS_METADATA, Severity.WARNING, path,
                "含有 macOS 解压产生的元数据文件，解压后可能出现多余文件",
                "macOS 压缩时会写入 __MACOSX 目录、.DS_Store 和 ._ 开头的资源分叉文件。",
                "移除这些文件或整个 __MACOSX 目录后重新打包。",
                new Fix(Fix.Kind.REMOVE, "")));
        }
        return issues;
    }

    private static List<String> segments(String path) {
        return List.of(path.split("/", -1));
    }

    private static String lastSegment(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static List<String> others(List<String> group, String path) {
        return group.stream().filter(other -> !other.equals(path)).toList();
    }

    /** 取路径段的设备名部分，忽略扩展名和结尾的点、空格。 */
    private static String deviceName(String segment) {
        int end = segment.length();
        while (end > 0 && (segment.charAt(end - 1) == '.' || segment.charAt(end - 1) == ' ')) {
            end--;
        }
        String trimmed = segment.substring(0, end);
        int dot = trimmed.indexOf('.');
        return dot < 0 ? trimmed : trimmed.substring(0, dot);
    }

    private static Fix trailingRename(String path, Set<String> taken) {
        List<String> parts = new ArrayList<>();
        for (String segment : segments(path)) {
            int end = segment.length();
            while (end > 0 && (segment.charAt(end - 1) == '.' || segment.charAt(end - 1) == ' ')) {
                end--;
            }
            String trimmed = segment.substring(0, end);
            if (trimmed.isEmpty()) {
                return null;
            }
            parts.add(trimmed);
        }
        return new Fix(Fix.Kind.RENAME, reserveTarget(String.join("/", parts), taken));
    }

    /** 组里已经规范的那个路径保持不动；都规范（或都不规范）时保留排序后的第一个。 */
    private static String canonicalKeeper(List<String> group, UnaryOperator<String> canonical) {
        for (String path : group) {
            if (path.equals(canonical.apply(path))) {
                return path;
            }
        }
        return group.get(0);
    }

    /**
     * 选一个不重复的目标名：先试原名，被占用时在扩展名前追加 (2)、(3)…
     * “被占用”同时看原字符串和 NFC+小写后的等价形式，避免新名字在 macOS/Windows 上又撞车。
     */
    private static String reserveTarget(String base, Set<String> taken) {
        String candidate = base;
        for (int index = 2; !isFree(candidate, taken); index++) {
            candidate = numbered(base, index);
        }
        taken.add(candidate);
        taken.add(occupiedKey(candidate));
        return candidate;
    }

    private static boolean isFree(String path, Set<String> taken) {
        return !taken.contains(path) && !taken.contains(occupiedKey(path));
    }

    /** 在扩展名前插入序号：docs/说明.MD → docs/说明 (2).md */
    private static String numbered(String base, int index) {
        int slash = base.lastIndexOf('/');
        String directory = slash < 0 ? "" : base.substring(0, slash + 1);
        String name = slash < 0 ? base : base.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        String stem = dot <= 0 ? name : name.substring(0, dot);
        String extension = dot <= 0 ? "" : name.substring(dot);
        return directory + stem + " (" + index + ")" + extension;
    }

    /** 文件系统在 macOS/Windows 上折叠大小写，Unicode 归一化也可能等价；用这个键比较。 */
    private static String occupiedKey(String path) {
        return Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static String abbreviate(String text) {
        return text.length() <= ABBREVIATE_AT ? text : text.substring(0, ABBREVIATE_AT) + "…";
    }

    private static String describe(char character) {
        if (character < 0x20 || character == 0x7F) {
            return String.format("U+%04X（控制字符）", (int) character);
        }
        return "'" + character + "'" + String.format("（U+%04X）", (int) character);
    }

    private static boolean isInvisible(int codePoint) {
        return codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D
            || codePoint == 0x200E || codePoint == 0x200F || codePoint == 0x2060
            || codePoint == 0xFEFF
            || (codePoint >= 0x202A && codePoint <= 0x202E)
            || (codePoint >= 0x2066 && codePoint <= 0x2069);
    }

    private static String invisibleName(int codePoint) {
        return switch (codePoint) {
            case 0x200B -> "零宽空格";
            case 0x200C -> "零宽非连接符";
            case 0x200D -> "零宽连接符";
            case 0x200E -> "从左到右标记";
            case 0x200F -> "从右到左标记";
            case 0x202A -> "从左到右嵌入符";
            case 0x202B -> "从右到左嵌入符";
            case 0x202C -> "方向格式结束符";
            case 0x202D -> "从左到右覆盖符";
            case 0x202E -> "从右到左覆盖符";
            case 0x2060 -> "词连接符";
            case 0x2066 -> "从左到右隔离符";
            case 0x2067 -> "从右到左隔离符";
            case 0x2068 -> "方向隔离符";
            case 0x2069 -> "隔离结束符";
            case 0xFEFF -> "字节顺序标记（BOM）";
            default -> "不可见字符";
        };
    }

    private enum Severity {
        ISSUE, WARNING
    }

    private record Issue(String ruleId, Severity severity, String path, String message,
                         String detail, String suggestion, Fix fix) { }
}
