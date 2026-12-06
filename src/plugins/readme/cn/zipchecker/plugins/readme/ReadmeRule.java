package cn.zipchecker.plugins.readme;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReadmeRule implements CheckRule {
    private static final String README = "project/README.md";
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final Pattern URI_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:");
    private static final String MARKDOWN_PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~";

    @Override
    public String id() {
        return "readme";
    }

    @Override
    public String title() {
        return "README 链接检查";
    }

    @Override
    public RuleResult check(ArchiveView archive, Options options) throws IOException {
        if (!archive.contains(README)) {
            return new RuleResult(id(), title(), RuleResult.Status.INCOMPLETE, List.of(
                new Finding("缺少 README", README, 0, "本项需要读取包内 README 才能检查链接。",
                    "补上 README 后重新打包检查。")
            ));
        }

        List<Finding> findings = new ArrayList<>();
        List<String> lines = archive.readText(README).lines().toList();
        String fence = "";
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            Matcher marker = FENCE.matcher(line);
            if (!fence.isEmpty()) {
                if (marker.matches() && marker.group(1).charAt(0) == fence.charAt(0)
                        && marker.group(1).length() >= fence.length() && marker.group(2).isBlank()) {
                    fence = "";
                }
            } else if (marker.matches()) {
                fence = marker.group(1);
            } else {
                checkLine(archive.files(), line, index + 1, findings);
            }
        }
        RuleResult.Status status = findings.isEmpty() ? RuleResult.Status.PASS : RuleResult.Status.ISSUE;
        return new RuleResult(id(), title(), status, findings);
    }

    private static void checkLine(Set<String> files, String line, int lineNumber, List<Finding> findings) {
        Deque<Boolean> imageLabels = new ArrayDeque<>();
        for (int index = 0; index < line.length(); index++) {
            char current = line.charAt(index);
            if (isEscape(line, index)) {
                index++;
            } else if (current == '`') {
                int afterMarker = afterRun(line, index, '`');
                int closingMarker = closingCodeMarker(line, afterMarker, afterMarker - index);
                index = (closingMarker < 0 ? afterMarker : closingMarker) - 1;
            } else if (current == '!' && index + 1 < line.length() && line.charAt(index + 1) == '[') {
                imageLabels.push(true);
                index++;
            } else if (current == '[') {
                imageLabels.push(false);
            } else if (current == ']' && !imageLabels.isEmpty()) {
                boolean image = imageLabels.pop();
                if (index + 1 < line.length() && line.charAt(index + 1) == '(') {
                    Destination destination = parseDestination(line, index + 2);
                    if (destination != null) {
                        if (!image) {
                            checkDestination(files, lineNumber, line, destination.path(), findings);
                        }
                        index = destination.end();
                    }
                }
            }
        }
    }

    private static int closingCodeMarker(String line, int start, int length) {
        int marker = line.indexOf('`', start);
        while (marker >= 0) {
            int afterMarker = afterRun(line, marker, '`');
            if (afterMarker - marker == length) {
                return afterMarker;
            }
            marker = line.indexOf('`', afterMarker);
        }
        return -1;
    }

    private static int afterRun(String line, int start, char marker) {
        int index = start;
        while (index < line.length() && line.charAt(index) == marker) {
            index++;
        }
        return index;
    }

    private static Destination parseDestination(String line, int start) {
        int pathStart = skipWhitespace(line, start);
        int pathEnd = pathStart;
        boolean angled = pathStart < line.length() && line.charAt(pathStart) == '<';
        if (angled) {
            pathStart++;
            pathEnd = pathStart;
            while (pathEnd < line.length() && line.charAt(pathEnd) != '>') {
                if (line.charAt(pathEnd) == '<') {
                    return null;
                }
                pathEnd += isEscape(line, pathEnd) ? 2 : 1;
            }
            if (pathEnd == line.length()) {
                return null;
            }
        } else {
            int parentheses = 0;
            while (pathEnd < line.length()) {
                char current = line.charAt(pathEnd);
                if (isEscape(line, pathEnd)) {
                    pathEnd += 2;
                    continue;
                }
                if (current == ')' && parentheses == 0) {
                    break;
                }
                if (Character.isWhitespace(current)) {
                    if (parentheses > 0) {
                        return null;
                    }
                    break;
                }
                if (current == '(') {
                    parentheses++;
                } else if (current == ')') {
                    parentheses--;
                }
                pathEnd++;
            }
        }

        int afterPath = angled ? pathEnd + 1 : pathEnd;
        int end = skipWhitespace(line, afterPath);
        if (end > afterPath && end < line.length() && line.charAt(end) != ')') {
            end = skipTitle(line, end);
        }
        if (end == line.length() || line.charAt(end) != ')') {
            return null;
        }
        return new Destination(line.substring(pathStart, pathEnd), end);
    }

    private static int skipTitle(String line, int start) {
        char opener = line.charAt(start);
        if (opener != '"' && opener != '\'' && opener != '(') {
            return start;
        }
        char closer = opener == '(' ? ')' : opener;
        int index = start + 1;
        while (index < line.length() && line.charAt(index) != closer) {
            index += isEscape(line, index) ? 2 : 1;
        }
        return index == line.length() ? index : skipWhitespace(line, index + 1);
    }

    private static int skipWhitespace(String line, int start) {
        int index = start;
        while (index < line.length() && Character.isWhitespace(line.charAt(index))) {
            index++;
        }
        return index;
    }

    private static boolean isEscape(String text, int index) {
        return text.charAt(index) == '\\' && index + 1 < text.length()
            && MARKDOWN_PUNCTUATION.indexOf(text.charAt(index + 1)) >= 0;
    }

    private static String unescape(String destination) {
        StringBuilder result = new StringBuilder(destination.length());
        for (int index = 0; index < destination.length(); index++) {
            if (isEscape(destination, index)) {
                index++;
            }
            result.append(destination.charAt(index));
        }
        return result.toString();
    }

    private static void checkDestination(Set<String> files, int lineNumber, String line, String raw,
                                         List<Finding> findings) {
        String destination = unescape(raw);
        if (destination.startsWith("/") || URI_SCHEME.matcher(destination).find()) {
            return;
        }
        int suffix = destination.length();
        for (char marker : new char[] { '#', '?' }) {
            int index = destination.indexOf(marker);
            if (index >= 0) {
                suffix = Math.min(index, suffix);
            }
        }
        if (suffix == 0) {
            return;
        }
        String target;
        boolean directoryOnly;
        try {
            String decoded = URLDecoder.decode(destination.substring(0, suffix).replace("+", "%2B"),
                StandardCharsets.UTF_8);
            directoryOnly = decoded.endsWith("/");
            target = resolveInsideArchive(decoded);
        } catch (IllegalArgumentException invalid) {
            findings.add(new Finding("README 链接路径有误", README, lineNumber, line.strip(),
                "请使用指向提交包内文件的相对路径，链接中的空格可写成 %20。"));
            return;
        }
        if (target.isEmpty() || (!directoryOnly && files.contains(target))
                || files.stream().anyMatch(path -> path.startsWith(target + "/"))) {
            return;
        }
        List<String> similarFiles = files.stream().filter(path -> path.equalsIgnoreCase(target)).limit(2).toList();
        String suggestion = similarFiles.size() == 1 && !directoryOnly
            ? "请按包内实际文件名修改大小写，例如 " + similarFiles.get(0) + "。"
            : "请核对目标路径 " + target + "，并修改链接或补入目标文件。";
        findings.add(new Finding("README 链接找不到文件", README, lineNumber, line.strip(), suggestion));
    }

    private static String resolveInsideArchive(String destination) {
        if (destination.startsWith("/") || destination.indexOf('\\') >= 0 || destination.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Invalid relative link");
        }
        List<String> segments = new ArrayList<>(List.of("project"));
        for (String segment : destination.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (segments.isEmpty()) {
                    throw new IllegalArgumentException("Link leaves archive");
                }
                segments.remove(segments.size() - 1);
            } else {
                segments.add(segment);
            }
        }
        return String.join("/", segments);
    }

    private record Destination(String path, int end) { }
}
