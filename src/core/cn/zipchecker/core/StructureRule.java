package cn.zipchecker.core;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.api.RuleResult.Status;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class StructureRule {
    static final String ID = "structure";
    private static final String TITLE = "提交材料检查";
    private static final List<String> REQUIRED_FILES = List.of(
            "project/README.md", "project/LICENSE", "project/docs/DESIGN.docx",
            "project/.git/HEAD", "release/RELEASE.md");
    private static final Set<String> TOOL_DIRECTORIES = Set.of(".idea", ".vscode", "__pycache__");
    private static final Set<String> METADATA_FILES = Set.of(".ds_store", "thumbs.db", "desktop.ini", ".gitkeep");

    private StructureRule() {
    }

    static List<String> artifacts(ZipArchive archive) {
        return archive.files().stream()
                .filter(path -> path.startsWith("release/"))
                .filter(path -> !path.equalsIgnoreCase("release/RELEASE.md"))
                .filter(path -> !METADATA_FILES.contains(lastSegment(path).toLowerCase(Locale.ROOT)))
                .sorted()
                .toList();
    }

    static RuleResult check(ZipArchive archive, List<String> artifacts) {
        List<Finding> findings = new ArrayList<>();
        if (archive.wrapper().isEmpty()) {
            findings.add(new Finding("没有找到唯一的外层项目目录", "", 0,
                    "project 和 release 应位于同一个项目目录中。",
                    "先将材料放进组号与项目名组成的目录，再压缩此目录。"));
        }
        for (String path : REQUIRED_FILES) {
            if (!archive.contains(path)) {
                findings.add(new Finding("缺少必交文件", path, 0, "",
                        "核对原始文件的位置和名称，补齐后重新打包。"));
            }
        }
        if (artifacts.isEmpty()) {
            findings.add(new Finding("缺少发行文件", "release/", 0, "",
                    "将已验证的发行文件或可运行目录放入 release，再重新打包。"));
        }

        boolean hasIssues = !findings.isEmpty();
        if (!archive.outsideWrapper().isEmpty()) {
            String first = archive.outsideWrapper().get(0);
            findings.add(new Finding("外层目录旁还有文件", first, 0,
                    "共 " + archive.outsideWrapper().size() + " 个文件在项目目录之外。",
                    "重新打包时只选择项目目录。"));
        }
        for (String path : cleanupDirectories(archive.files())) {
            findings.add(new Finding("建议清理工具目录", path, 0, "",
                    "核对这些文件是否用于交付，整理后重新打包。"));
        }
        Status status = hasIssues ? Status.ISSUE : findings.isEmpty() ? Status.PASS : Status.WARNING;
        return new RuleResult(ID, TITLE, status, findings);
    }

    private static Set<String> cleanupDirectories(Set<String> files) {
        Set<String> directories = new LinkedHashSet<>();
        for (String file : files) {
            if (!file.startsWith("project/") || file.startsWith("project/.git/")) {
                continue;
            }
            String[] parts = file.split("/");
            for (int index = 1; index < parts.length - 1; index++) {
                if (TOOL_DIRECTORIES.contains(parts[index])) {
                    directories.add(String.join("/", Arrays.copyOfRange(parts, 0, index + 1)) + "/");
                    break;
                }
            }
        }
        return directories;
    }

    private static String lastSegment(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
