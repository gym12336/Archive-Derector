package cn.zipchecker.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record SubmissionManifest(String root, Map<String, Material> materials) {
    private static final int MAX_TEXT_BYTES = 512 * 1024;
    private static final Pattern BULLET = Pattern.compile(
            "^(?:[-*+]\\s+|\\d+[.、)）]\\s*)(?:\\[[ xX]\\]\\s+)?");
    private static final Pattern ROOT = Pattern.compile(
            "^(?:根目录|外层目录|root)\\s*[:：=]\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REQUIRED = Pattern.compile(
            "^(?:(?:必交(?:文件|材料)?|required)\\s*[:：]\\s*"
                    + "|(?:请提交|请提供)(?:以下材料)?(?:\\s*[:：]\\s*|\\s+))(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern OPTIONAL = Pattern.compile(
            "^(?:可选(?:文件|材料)?|optional)\\s*[:：]\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HASH = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern FILE_LABEL = Pattern.compile("[^/]+\\.[\\p{L}\\p{N}_-]+$");
    private static final Set<String> PATH_HEADERS = Set.of("path", "路径", "文件路径", "材料路径", "文件名");
    private static final Set<String> KNOWN_TITLES = Set.of(
            "材料清单", "提交材料清单", "必交材料", "必交文件", "可选材料", "可选文件",
            "manifest", "checklist");

    record Material(String path, String sha256, boolean required) {
        boolean directory() {
            return path.endsWith("/");
        }
    }

    SubmissionManifest {
        materials = Collections.unmodifiableMap(new LinkedHashMap<>(materials));
    }

    static String readUtf8(InputStream input, String description) throws IOException {
        byte[] bytes = input.readNBytes(MAX_TEXT_BYTES + 1);
        if (bytes.length > MAX_TEXT_BYTES) {
            throw new IOException(description + "超过 512 KB，请提供只包含材料路径的清单。");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new IOException(description + "请使用 UTF-8 编码的文本文件。", invalid);
        }
    }

    static SubmissionManifest parse(String content) throws IOException {
        if (content.length() > MAX_TEXT_BYTES) {
            throw new IOException("材料清单过长，请提供只包含材料路径的清单。");
        }
        Map<String, Material> materials = new LinkedHashMap<>();
        Set<String> folded = new HashSet<>();
        String root = "";
        boolean csv = false;
        String[] lines = content.replaceFirst("^\\uFEFF", "").split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("```")
                    || line.startsWith("~~~") || KNOWN_TITLES.contains(line.toLowerCase(Locale.ROOT))) {
                continue;
            }
            line = BULLET.matcher(line).replaceFirst("").strip();
            try {
                Matcher rootLine = ROOT.matcher(line);
                if (rootLine.matches()) {
                    if (!root.isEmpty()) {
                        throw new IOException("只能指定一个外层目录。");
                    }
                    root = normalizeRoot(rootLine.group(1));
                    continue;
                }

                Matcher optionalLine = OPTIONAL.matcher(line);
                Matcher requiredLine = REQUIRED.matcher(line);
                boolean required = !optionalLine.matches();
                if (!required) {
                    line = optionalLine.group(1).strip();
                } else if (requiredLine.matches()) {
                    line = requiredLine.group(1).strip();
                }

                String[] columns = columns(line);
                if (header(columns)) {
                    csv = line.indexOf(',') >= 0 && line.indexOf('|') < 0;
                    continue;
                }
                if (separator(columns)) {
                    continue;
                }
                if (isColumns(line, columns, csv)) {
                    if (columns.length > 2) {
                        throw new IOException("每条记录只需材料路径和可选的 SHA-256。");
                    }
                    addMaterial(materials, folded, columns[0],
                            columns.length == 2 ? columns[1] : "", required);
                } else {
                    for (String value : splitPaths(line)) {
                        addMaterial(materials, folded, value, "", required);
                    }
                }
            } catch (IOException invalid) {
                throw new IOException("材料清单第 " + (index + 1) + " 行。" + invalid.getMessage(), invalid);
            }
        }
        if (materials.values().stream().noneMatch(Material::required)) {
            throw new IOException("材料清单没有必交项目。请至少填写一个要核对的文件或目录。");
        }
        SubmissionZip.validateHierarchy(materials.keySet());
        return new SubmissionManifest(root, materials);
    }

    private static String normalizeRoot(String raw) throws IOException {
        String name = SubmissionZip.normalize(unquote(raw.strip()), false);
        if (name.indexOf('/') >= 0) {
            throw new IOException("外层目录请填写一个目录名，例如「03_项目名」。");
        }
        return name;
    }

    private static void addMaterial(Map<String, Material> materials, Set<String> folded, String rawPath,
                                    String rawHash, boolean required) throws IOException {
        String value = rawPath.strip();
        String path = unquote(value);
        if (value.equals(path) && !looksLikePath(path)) {
            throw new IOException("请填写文件的具体路径，例如「docs/DESIGN.docx」。");
        }
        boolean directory = path.endsWith("/") || path.endsWith("\\");
        path = SubmissionZip.normalize(path, directory);
        String hash = unquote(rawHash.strip()).toLowerCase(Locale.ROOT);
        if (!hash.isEmpty() && (directory || !HASH.matcher(hash).matches())) {
            throw new IOException("SHA-256 应是文件内容的 64 位十六进制摘要。");
        }
        if (!folded.add(path.toLowerCase(Locale.ROOT))) {
            throw new IOException("材料路径重复或只相差大小写「" + path + "」。");
        }
        materials.put(path, new Material(path, hash, required));
    }

    private static boolean looksLikePath(String value) {
        if (value.isBlank() || value.indexOf('。') >= 0 || value.indexOf('？') >= 0
                || value.indexOf('！') >= 0 || value.indexOf('：') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('`') >= 0 || value.startsWith("请提交") || value.startsWith("请提供")) {
            return false;
        }
        return value.indexOf('/') >= 0 || value.indexOf('\\') >= 0 || FILE_LABEL.matcher(value).matches()
                || value.matches("[\\p{L}\\p{N}_.-]+") && value.codePoints().allMatch(codePoint -> codePoint < 128);
    }

    private static boolean header(String[] columns) {
        if (columns.length == 0 || !PATH_HEADERS.contains(unquote(columns[0].strip()).toLowerCase(Locale.ROOT))) {
            return false;
        }
        return columns.length == 1 || columns.length == 2
                && unquote(columns[1].strip()).toLowerCase(Locale.ROOT).replace("-", "").equals("sha256");
    }

    private static boolean separator(String[] columns) {
        for (String column : columns) {
            if (!column.strip().matches(":?-{3,}:?")) {
                return false;
            }
        }
        return columns.length > 0;
    }

    private static boolean isColumns(String line, String[] values, boolean csv) {
        if (line.indexOf('|') >= 0 || line.indexOf('\t') >= 0 || csv) {
            return true;
        }
        return values.length == 2 && (values[1].isBlank()
                || HASH.matcher(unquote(values[1].strip())).matches());
    }

    private static String[] columns(String line) {
        if (line.indexOf('|') >= 0) {
            return line.replaceFirst("^\\|", "").replaceFirst("\\|$", "").split("\\|", -1);
        }
        if (line.indexOf('\t') >= 0) {
            return line.split("\\t", -1);
        }
        return splitDelimited(line, ",");
    }

    private static String[] splitPaths(String line) {
        return splitDelimited(line.replaceFirst("[。；;]\\s*$", ""), ",、，；;");
    }

    private static String[] splitDelimited(String line, String delimiters) {
        List<String> fields = new ArrayList<>();
        char quote = 0;
        int start = 0;
        for (int index = 0; index < line.length(); index++) {
            char current = line.charAt(index);
            if (current == quote) {
                quote = 0;
            } else if (quote == 0 && (current == '"' || current == '`')) {
                quote = current;
            } else if (quote == 0 && delimiters.indexOf(current) >= 0) {
                fields.add(line.substring(start, index));
                start = index + 1;
            }
        }
        fields.add(line.substring(start));
        return fields.toArray(String[]::new);
    }

    private static String unquote(String value) {
        if (value.length() > 1 && ((value.startsWith("`") && value.endsWith("`"))
                || (value.startsWith("\"") && value.endsWith("\"")))) {
            return value.substring(1, value.length() - 1).replace("\"\"", "\"").strip();
        }
        return value;
    }
}

