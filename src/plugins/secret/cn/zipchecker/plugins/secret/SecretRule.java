 package cn.zipchecker.plugins.secret;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 敏感信息检查：扫描提交包内文本文件中的密钥、令牌、口令与私钥，
 * 以及疑似私钥/密钥库文件名。报告不回显命中的明文内容。
 */
public final class SecretRule implements CheckRule {

    private record Detection(String label, Pattern pattern) { }

    // 高置信度：格式本身足够特异，直接匹配。
    private static final List<Detection> DETECTIONS = List.of(
        new Detection("私钥", Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
        new Detection("AWS 访问密钥", Pattern.compile("\\bA[KS]IA[0-9A-Z]{16}\\b")),
        new Detection("GitHub 令牌", Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b")),
        new Detection("OpenAI API 密钥", Pattern.compile("\\bsk-[A-Za-z0-9]{20,}\\b")),
        new Detection("Slack 令牌", Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b")),
        new Detection("Stripe 密钥", Pattern.compile("\\b(?:sk|pk|rk)_(?:live|test)_[A-Za-z0-9]{10,}\\b")),
        new Detection("Google API 密钥", Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}\\b")),
        new Detection("JWT 令牌", Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b")),
        new Detection("身份证号", Pattern.compile("\\b[1-9]\\d{5}(18|19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx]\\b")),
        new Detection("手机号", Pattern.compile("\\b1[3-9]\\d{9}\\b"))
    );

    // 赋值型：常见键名 = 值。不用 \b 前缀，以便命中 DB_PASSWORD 这类下划线命名。
    private static final Pattern ASSIGNED_SECRET = Pattern.compile(
        "(?i)(password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)"
            + "\\s*[:=]\\s*['\"]?([^'\"\\s,;]+)['\"]?");
    private static final Pattern CONNECTION_URL = Pattern.compile(
        "(?i)\\b(?:mongodb(?:\\+srv)?|mysql|mariadb|postgres(?:ql)?|redis)://([^/\\s@:]+):([^/\\s@]+)@");

    private static final Set<String> TEXT_EXTENSIONS = Set.of(
        ".txt", ".md", ".markdown", ".csv", ".json", ".xml", ".yml", ".yaml",
        ".toml", ".ini", ".conf", ".cfg", ".properties", ".env",
        ".sh", ".bash", ".bat", ".cmd", ".ps1",
        ".py", ".js", ".ts", ".jsx", ".tsx", ".java", ".cs", ".go", ".rs", ".rb", ".php",
        ".sql", ".kt", ".kts", ".swift", ".pl", ".r", ".c", ".h", ".cpp", ".hpp",
        ".gradle", ".lock");

    private static final Set<String> TEXT_FILE_NAMES = Set.of(
        "dockerfile", "makefile", "readme", "license", ".npmrc", ".pypirc", ".netrc", ".htpasswd");

    private static final Set<String> KEY_FILE_EXTENSIONS = Set.of(
        ".pem", ".p12", ".pfx", ".jks", ".keystore", ".key");

    private static final Set<String> KEY_FILE_NAMES = Set.of(
        "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519");

    private static final Set<String> PLACEHOLDERS = Set.of(
        "password", "passwd", "pwd", "secret", "token", "apikey", "api_key", "accesskey", "key",
        "example", "sample", "demo", "dummy", "test", "changeme", "yourpassword", "yourtoken",
        "yourkey", "placeholder", "xxx", "xxxx", "xxxxx", "xxxxxx",
        "true", "false", "null", "none", "nil", "empty", "n/a", "todo");

    @Override
    public String id() {
        return "secret";
    }

    @Override
    public String title() {
        return "敏感信息检查";
    }

    @Override
    public RuleResult check(ArchiveView archive, Options options) {
        List<Finding> findings = new ArrayList<>();
        for (String path : archive.files()) {
            if (isKeyFile(path)) {
                findings.add(keyFileFinding(path));
                continue;
            }
            if (!isText(path)) {
                continue;
            }
            String content;
            try {
                content = archive.readText(path);
            } catch (IOException unreadable) {
                continue; // 非 UTF-8 文本或超过 2 MB，跳过而非误报。
            }
            scanContent(path, content, findings);
        }
        RuleResult.Status status = findings.isEmpty() ? RuleResult.Status.PASS : RuleResult.Status.ISSUE;
        return new RuleResult(id(), title(), status, findings);
    }

    private static void scanContent(String path, String content, List<Finding> findings) {
        String[] lines = content.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String kind = detect(lines[index]);
            if (kind != null) {
                int lineNumber = index + 1;
                String suggestion = isPersonalInfo(kind)
                    ? "如无需提交请移除，或对号码脱敏处理后重新打包。"
                    : "移除或改为从环境变量读取，并作废已泄露的凭据后重新打包。";
                findings.add(new Finding("疑似 " + kind, path, lineNumber,
                    "第 " + lineNumber + " 行含疑似" + kind + "（报告中不回显具体内容）。",
                    suggestion));
            }
        }
    }

    private static boolean isPersonalInfo(String kind) {
        return "身份证号".equals(kind) || "手机号".equals(kind);
    }

    private static String detect(String line) {
        for (Detection detection : DETECTIONS) {
            if (detection.pattern().matcher(line).find()) {
                return detection.label();
            }
        }
        Matcher assigned = ASSIGNED_SECRET.matcher(line);
        while (assigned.find()) {
            if (looksReal(assigned.group(2))) {
                return "硬编码" + labelOf(assigned.group(1));
            }
        }
        Matcher url = CONNECTION_URL.matcher(line);
        if (url.find() && looksReal(url.group(2))) {
            return "连接串中的口令";
        }
        return null;
    }

    private static String labelOf(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        if (lower.contains("password") || lower.contains("passwd") || lower.equals("pwd")) {
            return "口令";
        }
        if (lower.contains("token")) {
            return "令牌";
        }
        if (lower.contains("access")) {
            return "访问密钥";
        }
        return "密钥";
    }

    private static boolean looksReal(String value) {
        String v = value.strip();
        if (v.length() < 6) {
            return false;
        }
        if (v.matches("\\d+") && v.length() < 12) {
            return false; // 短纯数字更像编号而非密钥。
        }
        if (v.chars().anyMatch(character -> "$<>{}()".indexOf(character) >= 0)) {
            return false; // 变量引用或占位符。
        }
        if (v.chars().distinct().count() == 1) {
            return false; // ****、aaaaaa 等占位。
        }
        String lower = v.toLowerCase(Locale.ROOT);
        if (PLACEHOLDERS.contains(lower)) {
            return false;
        }
        return !lower.startsWith("your") && !lower.startsWith("my")
            && !lower.contains("example") && !lower.contains("sample")
            && !lower.contains("dummy") && !lower.contains("placeholder")
            && !lower.contains("changeme") && !lower.contains("replace");
    }

    private static boolean isText(String path) {
        String name = baseName(path).toLowerCase(Locale.ROOT);
        if (TEXT_FILE_NAMES.contains(name)) {
            return true;
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 && TEXT_EXTENSIONS.contains(name.substring(dot));
    }

    private static boolean isKeyFile(String path) {
        String name = baseName(path).toLowerCase(Locale.ROOT);
        if (KEY_FILE_NAMES.contains(name)) {
            return true;
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 && KEY_FILE_EXTENSIONS.contains(name.substring(dot));
    }

    private static Finding keyFileFinding(String path) {
        return new Finding("发现疑似密钥或证书文件", path, 0,
            "文件名提示这是私钥或密钥库材料，通常不应随提交包分发。",
            "确认是否用于交付；如不需要，请从 ZIP 移除后重新打包。");
    }

    private static String baseName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
