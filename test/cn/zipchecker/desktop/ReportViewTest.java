package cn.zipchecker.desktop;

import cn.zipchecker.api.RuleResult;
import cn.zipchecker.api.RuleResult.Status;
import cn.zipchecker.core.Inspection;

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

public final class ReportViewTest {
    public static void main(String[] args) {
        RuleResult structure = rule("structure", "结构检查", Status.PASS);
        RuleResult brokenLink = rule("readme", "README 链接检查", Status.ISSUE);
        RuleResult releaseIssue = rule("release", "发行文件核对", Status.ISSUE);
        RuleResult repairedLink = rule("readme", "README 链接检查", Status.PASS);
        RuleResult incompleteRelease = rule("release", "发行文件核对", Status.INCOMPLETE);
        Inspection original = report("assignment.zip", structure, brokenLink, releaseIssue);

        Inspection partiallyFixed = report("assignment.zip", structure, repairedLink, incompleteRelease);
        expect(List.of("复查后通过　README 链接检查", "待复查　发行文件核对"),
                ReportView.recheckSummary(original, partiallyFixed));

        Inspection disabled = report("assignment.zip", structure, brokenLink);
        expect(List.of("待复查　发行文件核对"), ReportView.recheckSummary(original, disabled));

        Inspection anotherFile = report("other.zip", structure, repairedLink, incompleteRelease);
        expect(List.of(), ReportView.recheckSummary(original, anotherFile));
        expect(List.of(), ReportView.recheckSummary(null, original));
        System.out.println("Report recheck checks passed.");
    }

    private static RuleResult rule(String id, String title, Status status) {
        return new RuleResult(id, title, status, List.of());
    }

    private static Inspection report(String fileName, RuleResult... results) {
        return new Inspection(Path.of(fileName), 0, FileTime.fromMillis(0), List.of(results), List.of());
    }

    private static void expect(List<String> expected, List<String> actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but was " + actual);
        }
    }
}
