package cn.zipchecker.desktop;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.core.Inspection;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Scrollable;

final class ReportView extends JPanel implements Scrollable {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    ReportView() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 3));
        getAccessibleContext().setAccessibleName("检查报告");
    }

    void showEmpty() {
        showState("检查结果", "打开作业 ZIP 后，这里会显示发现的问题和修复建议。",
                Appearance.MUTED, Appearance.WHITE);
    }

    void showLoading() {
        showState("正在检查当前 ZIP", "读取包内文件并运行已启用的检查。",
                Appearance.ACCENT, Appearance.WHITE);
    }

    void showError(String detail) {
        showState("无法完成检查", detail, Appearance.RED, Appearance.SOFT_RED);
    }

    private void showState(String title, String detail, Color text, Color fill) {
        removeAll();
        JPanel card = card(fill);
        card.add(Appearance.label(title, 16, true, text));
        card.add(Box.createVerticalStrut(4));
        card.add(Appearance.text(detail, 13, Appearance.MUTED));
        add(card);
        refresh();
    }

    void showResults(Inspection inspection, Inspection previous) {
        removeAll();
        List<RuleResult> results = ordered(inspection.results());
        int passed = count(results, RuleResult.Status.PASS);
        int issues = count(results, RuleResult.Status.ISSUE);
        int incomplete = count(results, RuleResult.Status.INCOMPLETE);
        int warnings = count(results, RuleResult.Status.WARNING);

        String title = "已执行 " + results.size() + " 项检查";
        JPanel summary = card(Appearance.WHITE);
        summary.add(Appearance.label(title, 16, true, Appearance.TEXT));
        summary.add(Box.createVerticalStrut(5));
        JPanel counts = Appearance.transparent();
        counts.setLayout(new FlowLayout(FlowLayout.LEFT, 12, 0));
        counts.setAlignmentX(Component.LEFT_ALIGNMENT);
        counts.add(Appearance.label("通过 " + passed, 13, true, Appearance.GREEN));
        counts.add(Appearance.label("有问题 " + issues, 13, true, Appearance.RED));
        counts.add(Appearance.label("待处理 " + warnings, 13, true, Appearance.AMBER));
        counts.add(Appearance.label("未完成 " + incomplete, 13, true, Appearance.MUTED));
        summary.add(counts);
        for (String line : recheckSummary(previous, inspection)) {
            summary.add(Box.createVerticalStrut(6));
            summary.add(Appearance.text(line, 13, Appearance.MUTED));
        }
        add(summary);

        for (RuleResult result : results) {
            add(Box.createVerticalStrut(9));
            add(ruleCard(result));
        }
        refresh();
    }

    static List<String> recheckSummary(Inspection previous, Inspection current) {
        if (previous == null || !previous.path().equals(current.path())) {
            return List.of();
        }
        Map<String, RuleResult> currentById = current.results().stream()
                .collect(Collectors.toMap(RuleResult::id, Function.identity(), (first, second) -> first));
        List<String> cleared = new ArrayList<>();
        List<String> pending = new ArrayList<>();
        for (RuleResult before : previous.results()) {
            if (before.status() == RuleResult.Status.PASS) {
                continue;
            }
            RuleResult after = currentById.get(before.id());
            if (after == null || after.status() == RuleResult.Status.INCOMPLETE) {
                pending.add(before.title());
            } else if (after.status() == RuleResult.Status.PASS) {
                cleared.add(before.title());
            }
        }
        List<String> summary = new ArrayList<>();
        if (!cleared.isEmpty()) {
            summary.add("复查后通过　" + String.join("、", cleared));
        }
        if (!pending.isEmpty()) {
            summary.add("待复查　" + String.join("、", pending));
        }
        return summary;
    }

    private static JPanel ruleCard(RuleResult result) {
        Color tone = tone(result.status());
        JPanel rule = card(Appearance.WHITE);
        JPanel heading = Appearance.transparent();
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        heading.setLayout(new BorderLayout(10, 0));
        heading.add(Appearance.label(result.title(), 15, true, Appearance.TEXT), BorderLayout.WEST);
        JLabel badge = Appearance.label(statusText(result.status()), 12, true, tone);
        badge.setOpaque(true);
        badge.setBackground(background(result.status()));
        badge.setBorder(BorderFactory.createEmptyBorder(3, 9, 3, 9));
        heading.add(badge, BorderLayout.EAST);
        rule.add(heading);
        for (Finding finding : result.findings()) {
            rule.add(Box.createVerticalStrut(8));
            rule.add(Appearance.text(finding.message(), 14, tone));
            if (!finding.path().isBlank()) {
                rule.add(Appearance.text(location(finding), 12, Appearance.MUTED));
            }
            if (!finding.detail().isBlank()) {
                rule.add(Appearance.text(finding.detail(), 13, Appearance.TEXT));
            }
            if (!finding.suggestion().isBlank()) {
                rule.add(Appearance.text(finding.suggestion(), 13, Appearance.MUTED));
            }
        }
        return rule;
    }

    private static JPanel card(Color fill) {
        JPanel panel = Appearance.surface(fill, Appearance.LINE, false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(13, 16, 13, 16));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return panel;
    }

    private void refresh() {
        revalidate();
        repaint();
    }

    static String shareText(Inspection inspection) {
        StringBuilder text = new StringBuilder("ZIP 检查结果")
                .append(System.lineSeparator()).append(inspection.path().getFileName())
                .append(System.lineSeparator()).append("ZIP 修改时间 ")
                .append(timestamp(inspection)).append(System.lineSeparator());
        for (RuleResult result : ordered(inspection.results())) {
            text.append(System.lineSeparator()).append('[').append(statusText(result.status()))
                    .append("] ").append(result.title()).append(System.lineSeparator());
            for (Finding finding : result.findings()) {
                text.append("• ").append(finding.message()).append(System.lineSeparator());
                if (!finding.path().isBlank()) {
                    text.append("  ").append(location(finding)).append(System.lineSeparator());
                }
                if (!finding.suggestion().isBlank()) {
                    text.append("  ").append(finding.suggestion()).append(System.lineSeparator());
                }
            }
        }
        return text.toString();
    }

    static String timestamp(Inspection inspection) {
        return TIMESTAMP.format(inspection.modified().toInstant());
    }

    static String statusText(RuleResult.Status status) {
        return switch (status) {
            case PASS -> "通过";
            case ISSUE -> "有问题";
            case WARNING -> "待处理";
            case INCOMPLETE -> "未完成";
        };
    }

    private static String location(Finding finding) {
        return finding.line() > 0 ? finding.path() + "  第 " + finding.line() + " 行" : finding.path();
    }

    private static List<RuleResult> ordered(List<RuleResult> results) {
        return results.stream().sorted(Comparator.comparingInt(result -> switch (result.status()) {
            case ISSUE -> 0;
            case INCOMPLETE -> 1;
            case WARNING -> 2;
            case PASS -> 3;
        })).toList();
    }

    private static int count(List<RuleResult> results, RuleResult.Status status) {
        return (int) results.stream().filter(result -> result.status() == status).count();
    }

    private static Color tone(RuleResult.Status status) {
        return switch (status) {
            case PASS -> Appearance.GREEN;
            case ISSUE -> Appearance.RED;
            case WARNING -> Appearance.AMBER;
            case INCOMPLETE -> Appearance.MUTED;
        };
    }

    private static Color background(RuleResult.Status status) {
        return switch (status) {
            case PASS -> Appearance.SOFT_GREEN;
            case ISSUE -> Appearance.SOFT_RED;
            case WARNING -> Appearance.SOFT_AMBER;
            case INCOMPLETE -> Appearance.BACKGROUND;
        };
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return 18;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return Math.max(18, visible.height - 18);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return false;
    }
}
