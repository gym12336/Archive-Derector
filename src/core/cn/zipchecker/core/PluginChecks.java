package cn.zipchecker.core;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.RuleResult;

import java.util.ArrayList;
import java.util.List;

/**
 * 把插件检查结果并入工作台的材料报告。
 *
 * <p>工作台按材料清单核对后，用同一份报告展示插件结论：每项插件检查变一条状态行，
 * 非通过项的每条结论成为一个待确认条目。插件条目没有修复动作，需回到插件或原始文件处理。
 */
public final class PluginChecks {
    private static final String STRUCTURE = "structure";
    private static final int SUMMARY_LIMIT = 3;

    private PluginChecks() {
    }

    public static SubmissionReport merge(SubmissionReport report, List<RuleResult> results) {
        List<SubmissionReport.Check> checks = new ArrayList<>(report.checks());
        List<SubmissionReport.Issue> issues = new ArrayList<>(report.issues());
        for (RuleResult result : results) {
            if (STRUCTURE.equals(result.id())) {
                // 目录层级和提交材料已由材料核对报告，不重复列出。
                continue;
            }
            checks.add(new SubmissionReport.Check(result.title(), status(result.status()), summary(result)));
            if (result.status() == RuleResult.Status.PASS) {
                continue;
            }
            for (Finding finding : result.findings()) {
                issues.add(new SubmissionReport.Issue(finding.message(), finding.path(),
                        detail(finding), null, "", ""));
            }
        }
        return new SubmissionReport(report.archive(), report.archiveSha256(), report.manifestSource(),
                checks, issues);
    }

    private static SubmissionReport.Status status(RuleResult.Status status) {
        return switch (status) {
            case PASS -> SubmissionReport.Status.PASS;
            case ISSUE -> SubmissionReport.Status.ISSUE;
            case WARNING -> SubmissionReport.Status.WARNING;
            case INCOMPLETE -> SubmissionReport.Status.INCOMPLETE;
        };
    }

    private static String summary(RuleResult result) {
        if (result.findings().isEmpty()) {
            return result.status() == RuleResult.Status.PASS ? "检查通过。" : "";
        }
        if (result.status() == RuleResult.Status.PASS) {
            return result.findings().get(0).message();
        }
        List<String> messages = result.findings().stream().map(Finding::message)
                .limit(SUMMARY_LIMIT).toList();
        int hidden = result.findings().size() - messages.size();
        return hidden > 0
                ? String.join("；", messages) + "；另有 " + hidden + " 条。"
                : String.join("；", messages);
    }

    private static String detail(Finding finding) {
        if (finding.detail().isEmpty()) {
            return finding.suggestion();
        }
        if (finding.suggestion().isEmpty()) {
            return finding.detail();
        }
        return finding.detail() + " " + finding.suggestion();
    }
}
