package cn.zipchecker.tests;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.PluginChecks;
import cn.zipchecker.core.SubmissionReport;
import cn.zipchecker.core.SubmissionReport.Check;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Status;

import java.nio.file.Path;
import java.util.List;

public final class PluginChecksTest {
    public static void main(String[] args) {
        SubmissionReport base = new SubmissionReport(Path.of("demo.zip"), "sha", "材料清单.txt",
                List.of(new Check("提交材料", Status.PASS, "材料齐全")),
                List.of(new Issue("缺件", "", "缺少 project/LICENSE", null, "", "")));
        List<RuleResult> results = List.of(
                new RuleResult("structure", "提交材料检查", RuleResult.Status.ISSUE,
                        List.of(finding("缺少必交文件", "project/LICENSE"))),
                new RuleResult("readme", "README 链接检查", RuleResult.Status.PASS,
                        List.of(finding("README 链接均可打开", ""))),
                new RuleResult("portability", "跨平台解压兼容", RuleResult.Status.ISSUE, List.of(
                        finding("文件名使用了 Windows 保留设备名", "project/CON.txt"),
                        finding("文件名不是 UTF-8 编码", ""))));

        SubmissionReport merged = PluginChecks.merge(base, results);

        require(merged.checks().size() == 3, "material check plus readme and portability: " + merged.checks());
        require(merged.checks().get(0).title().equals("提交材料"), "the material check must stay first");
        require(merged.checks().stream().noneMatch(check -> check.title().equals("提交材料检查")),
                "the structure rule is already covered by the material checks");
        require(merged.checks().get(1).status() == Status.PASS, "readme should pass: " + merged.checks().get(1));
        require(merged.checks().get(2).status() == Status.ISSUE,
                "portability should be an issue: " + merged.checks().get(2));
        require(merged.issues().size() == 3, "one existing plus two portability findings: " + merged.issues());
        Issue pluginIssue = merged.issues().get(1);
        require(pluginIssue.repair() == null && pluginIssue.supplementPath().isEmpty(),
                "plugin findings must not offer a repair");
        require(pluginIssue.path().equals("project/CON.txt"), "the finding path must be kept");
        require(merged.issues().get(2).path().isEmpty(), "archive-wide findings keep an empty path");
        require(merged.archive().equals(base.archive()), "the archive must be preserved");
        require(merged.manifestSource().equals("材料清单.txt"), "the manifest source must be preserved");
        System.out.println("Plugin check merging assertions passed");
    }

    private static Finding finding(String message, String path) {
        return new Finding(message, path, 0, "detail", "suggestion");
    }

    private static void require(boolean condition, String explanation) {
        if (!condition) {
            throw new AssertionError(explanation);
        }
    }
}
