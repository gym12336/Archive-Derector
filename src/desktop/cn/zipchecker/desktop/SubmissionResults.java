package cn.zipchecker.desktop;

import cn.zipchecker.core.SubmissionReport;
import cn.zipchecker.core.SubmissionReport.Check;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Status;
import cn.zipchecker.desktop.WorkbenchStyle.ButtonKind;
import cn.zipchecker.desktop.WorkbenchStyle.Symbol;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

final class SubmissionResults extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final Color LIST_BACKGROUND = new Color(0xF8FAF9);

    private final Consumer<Issue> applyRepair;
    private final Consumer<Issue> supplyFile;
    private final Runnable repairAll;
    private final JButton fixAll = WorkbenchStyle.button("一键修复", ButtonKind.PRIMARY, this::repairAllSelected);
    private final JPanel checks = new JPanel(new GridLayout(0, 4, 8, 8));
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final StateIllustration illustration = new StateIllustration();
    private final JLabel blankTitle = WorkbenchStyle.label("", 17, true, WorkbenchStyle.INK);
    private final JTextPane blank = new JTextPane();
    private final JScrollPane stateMessage = scroll(blank);
    private final JLabel subtitle = WorkbenchStyle.label("", 12, false, WorkbenchStyle.MUTED);
    private final JLabel issueHeading = WorkbenchStyle.label("", 15, true, WorkbenchStyle.INK);
    private final JLabel detailPath = WorkbenchStyle.label("", 12, false, WorkbenchStyle.MUTED);
    private final JTextArea detail = WorkbenchStyle.text("", 13, WorkbenchStyle.INK);
    private final DefaultListModel<Issue> model = new DefaultListModel<>();
    private final JList<Issue> issues = new JList<>(model);
    private final JButton copy = WorkbenchStyle.button("复制结果", ButtonKind.SECONDARY, this::copyReport);
    private final JButton repair = WorkbenchStyle.button("预览修复", ButtonKind.PRIMARY, this::repairSelected);
    private final JButton supplement = WorkbenchStyle.button(
            "选择补充文件", ButtonKind.PRIMARY, this::supplementSelected);
    private SubmissionReport current;
    private boolean editable;

    SubmissionResults(Consumer<Issue> applyRepair, Consumer<Issue> supplyFile, Runnable repairAll) {
        super(new BorderLayout());
        this.applyRepair = applyRepair;
        this.supplyFile = supplyFile;
        this.repairAll = repairAll;
        setOpaque(false);
        setMinimumSize(new Dimension(340, 200));

        JPanel surface = WorkbenchStyle.panel(WorkbenchStyle.SURFACE, WorkbenchStyle.BORDER, 22);
        surface.setLayout(new BorderLayout(0, 10));
        surface.setBorder(BorderFactory.createEmptyBorder(14, 17, 14, 17));
        surface.add(header(), BorderLayout.NORTH);

        JPanel information = new JPanel(new BorderLayout(0, 10));
        information.setOpaque(false);
        checks.setOpaque(false);
        information.add(checks, BorderLayout.NORTH);
        content.setOpaque(false);
        content.add(emptyState(), "blank");
        content.add(issuesView(), "list");
        information.add(content, BorderLayout.CENTER);
        surface.add(information, BorderLayout.CENTER);
        add(surface, BorderLayout.CENTER);
        reset("选择 ZIP 和材料清单后开始检查。");
    }

    private JPanel header() {
        JPanel heading = Appearance.transparent();
        heading.setLayout(new BorderLayout(9, 5));
        heading.add(WorkbenchStyle.label("检查结果", 22, true, WorkbenchStyle.INK), BorderLayout.WEST);
        copy.setIcon(WorkbenchStyle.icon(Symbol.COPY, 15, WorkbenchStyle.ACCENT_DARK));
        copy.setIconTextGap(6);
        fixAll.setIcon(WorkbenchStyle.icon(Symbol.SCAN, 15, Color.WHITE));
        fixAll.setIconTextGap(6);
        fixAll.setVisible(false);
        JPanel actions = Appearance.transparent();
        actions.setLayout(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.add(fixAll);
        actions.add(copy);
        heading.add(actions, BorderLayout.EAST);
        heading.add(subtitle, BorderLayout.SOUTH);
        return heading;
    }

    private JPanel emptyState() {
        JPanel field = WorkbenchStyle.panel(LIST_BACKGROUND, WorkbenchStyle.BORDER, 16);
        field.setLayout(new GridBagLayout());
        field.setBorder(BorderFactory.createEmptyBorder(9, 12, 9, 12));
        JPanel center = Appearance.column();
        illustration.setAlignmentX(Component.CENTER_ALIGNMENT);
        blankTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        blankTitle.setHorizontalAlignment(SwingConstants.CENTER);
        blank.setBorder(BorderFactory.createEmptyBorder());
        blank.setEditable(false);
        blank.setOpaque(false);
        blank.setFont(WorkbenchStyle.font(13, false));
        blank.setForeground(WorkbenchStyle.MUTED);
        SimpleAttributeSet centered = new SimpleAttributeSet();
        StyleConstants.setAlignment(centered, StyleConstants.ALIGN_CENTER);
        blank.setParagraphAttributes(centered, true);
        stateMessage.setAlignmentX(Component.CENTER_ALIGNMENT);
        center.add(illustration);
        center.add(Box.createVerticalStrut(9));
        center.add(blankTitle);
        center.add(Box.createVerticalStrut(5));
        center.add(stateMessage);
        field.add(center);
        return field;
    }

    private JSplitPane issuesView() {
        issues.setOpaque(false);
        issues.setFixedCellHeight(51);
        issues.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        issues.setCellRenderer(new IssueRow());
        issues.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        issues.getAccessibleContext().setAccessibleName("检查问题列表");
        issues.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                updateDetails();
            }
        });
        JPanel listing = WorkbenchStyle.panel(LIST_BACKGROUND, WorkbenchStyle.BORDER, 15);
        listing.setLayout(new BorderLayout());
        listing.setBorder(BorderFactory.createEmptyBorder(4, 5, 4, 5));
        JScrollPane list = scroll(issues);
        list.getVerticalScrollBar().setUnitIncrement(18);
        listing.add(list, BorderLayout.CENTER);
        listing.setMinimumSize(new Dimension(100, 59));

        JPanel selected = WorkbenchStyle.panel(WorkbenchStyle.SURFACE, WorkbenchStyle.BORDER, 15);
        selected.setLayout(new BorderLayout(0, 5));
        selected.setBorder(BorderFactory.createEmptyBorder(9, 12, 8, 12));
        selected.setMinimumSize(new Dimension(120, 134));
        JPanel issueTitle = Appearance.column();
        issueTitle.add(issueHeading);
        issueTitle.add(detailPath);
        detailPath.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
        selected.add(issueTitle, BorderLayout.NORTH);
        detail.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
        selected.add(scroll(detail), BorderLayout.CENTER);
        JPanel actions = Appearance.transparent();
        actions.setLayout(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        repair.setIcon(WorkbenchStyle.icon(Symbol.ARROW_RIGHT, 15, Color.WHITE));
        repair.setHorizontalTextPosition(SwingConstants.LEFT);
        supplement.setIcon(WorkbenchStyle.icon(Symbol.PLUS, 15, Color.WHITE));
        actions.add(supplement);
        actions.add(repair);
        selected.add(actions, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, listing, selected);
        split.setUI(new BasicSplitPaneUI() {
            @Override
            public BasicSplitPaneDivider createDefaultDivider() {
                return new BasicSplitPaneDivider(this) {
                    @Override
                    public void paint(Graphics graphics) {
                        graphics.setColor(WorkbenchStyle.BORDER);
                        int x = getWidth() / 2;
                        int y = getHeight() / 2;
                        graphics.drawLine(x - 11, y, x + 11, y);
                    }
                };
            }
        });
        split.setOpaque(false);
        split.setBorder(null);
        split.setBackground(WorkbenchStyle.SURFACE);
        split.setDividerSize(11);
        split.setResizeWeight(0.54);
        split.setContinuousLayout(true);
        return split;
    }

    private static JScrollPane scroll(JComponent component) {
        JScrollPane scroll = new JScrollPane(component);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        WorkbenchStyle.styleScrollbars(scroll);
        return scroll;
    }

    void reset(String message) {
        current = null;
        checks.removeAll();
        checks.setVisible(false);
        model.clear();
        showState(message.startsWith("正在") ? "正在检查" : "等待检查", message, Status.INCOMPLETE);
        subtitle.setText("");
        subtitle.setToolTipText(null);
        copy.setVisible(false);
        fixAll.setVisible(false);
        revalidate();
        repaint();
    }

    void showError(String message) {
        reset(message);
        showState("检查未完成", message, Status.ISSUE);
    }

    void show(SubmissionReport report) {
        current = report;
        checks.removeAll();
        report.checks().forEach(this::addCheck);
        checks.setVisible(!report.checks().isEmpty());
        model.clear();
        model.addAll(report.issues());
        long fixable = report.issues().stream().filter(Issue::autoFixable).count();
        fixAll.setText("一键修复（" + fixable + "）");
        fixAll.setToolTipText("只应用插件检查给出的自动修改；材料类问题请逐项预览。");
        fixAll.setVisible(fixable > 0);
        fixAll.setEnabled(editable && fixable > 0);
        String source = report.manifestSource();
        String caption = (model.isEmpty() ? "没有待处理问题" : model.size() + " 项待处理")
                + (source.isBlank() ? "" : "   ·   清单  " + source);
        subtitle.setText(caption);
        subtitle.setToolTipText(caption);
        copy.setText("复制结果");
        copy.setVisible(true);
        if (model.isEmpty()) {
            boolean passed = report.checks().stream().allMatch(check -> check.status() == Status.PASS);
            showState(passed ? "检查通过" : "检查完成",
                    passed ? "材料符合本次清单和目录要求。" : "查看上方各项检查状态。",
                    passed ? Status.PASS : Status.INCOMPLETE);
        } else {
            cards.show(content, "list");
            issues.setSelectedIndex(0);
            issues.ensureIndexIsVisible(0);
        }
        revalidate();
        repaint();
    }

    private void showState(String title, String message, Status status) {
        illustration.setStatus(status);
        blankTitle.setText(title);
        blankTitle.setForeground(status == Status.ISSUE ? WorkbenchStyle.DANGER : WorkbenchStyle.INK);
        blank.setText(message);
        blank.setCaretPosition(0);
        Dimension size = new Dimension(254, status == Status.ISSUE ? 72 : 42);
        stateMessage.setPreferredSize(size);
        stateMessage.setMaximumSize(size);
        blank.setToolTipText(message);
        cards.show(content, "blank");
    }

    void enableEditing(boolean enabled) {
        editable = enabled;
        long fixable = current == null ? 0
                : current.issues().stream().filter(Issue::autoFixable).count();
        fixAll.setEnabled(enabled && fixable > 0);
        updateDetails();
    }

    private void repairAllSelected() {
        if (editable && current != null) {
            repairAll.run();
        }
    }

    private void addCheck(Check check) {
        Status status = check.status();
        Symbol symbol = switch (check.title()) {
            case "ZIP 读取" -> Symbol.ARCHIVE;
            case "目录层级" -> Symbol.FOLDER;
            default -> Symbol.LIST;
        };
        JPanel tile = WorkbenchStyle.panel(LIST_BACKGROUND, WorkbenchStyle.BORDER, 13);
        tile.setLayout(new BorderLayout(6, 0));
        tile.setBorder(BorderFactory.createEmptyBorder(8, 7, 8, 7));
        JLabel icon = WorkbenchStyle.glyph(symbol, 14, 26, ink(status), tint(status));
        icon.setToolTipText(check.detail());
        tile.add(icon, BorderLayout.WEST);
        JPanel labels = Appearance.column();
        labels.add(WorkbenchStyle.label(check.title(), 12, true, WorkbenchStyle.INK));
        labels.add(Box.createVerticalStrut(3));
        labels.add(WorkbenchStyle.label(statusText(status), 11, true, ink(status)));
        tile.add(labels, BorderLayout.CENTER);
        tile.setToolTipText(check.detail());
        labels.setToolTipText(check.detail());
        for (Component child : labels.getComponents()) {
            if (child instanceof JComponent part) {
                part.setToolTipText(check.detail());
            }
        }
        checks.add(tile);
    }

    private void updateDetails() {
        Issue issue = issues.getSelectedValue();
        issueHeading.setText(issue == null ? "" : issue.title());
        String path = issue == null ? "" : issue.path();
        detailPath.setVisible(!path.isBlank());
        detailPath.setText(path.isBlank() ? "" : "包内  /  " + path);
        detailPath.setToolTipText(path.isBlank() ? null : path);
        String message = issue == null ? "" : issue.detail();
        if (!detail.getText().equals(message)) {
            detail.setText(message);
            detail.setCaretPosition(0);
        }
        repair.setVisible(issue != null && issue.repair() != null);
        supplement.setVisible(issue != null && !issue.supplementPath().isEmpty());
        if (issue != null) {
            supplement.setText(issue.supplementPath().endsWith("/") ? "选择补充目录" : "选择补充文件");
        }
        repair.setEnabled(editable);
        supplement.setEnabled(editable);
    }

    private void repairSelected() {
        Issue issue = issues.getSelectedValue();
        if (editable && issue != null) {
            applyRepair.accept(issue);
        }
    }

    private void supplementSelected() {
        Issue issue = issues.getSelectedValue();
        if (editable && issue != null) {
            supplyFile.accept(issue);
        }
    }

    private void copyReport() {
        if (current == null) {
            return;
        }
        StringBuilder text = new StringBuilder(current.archive().getFileName().toString()).append('\n');
        if (!current.manifestSource().isBlank()) {
            text.append("材料清单 ").append(current.manifestSource()).append('\n');
        }
        current.checks().forEach(check -> text.append(check.title()).append(' ')
                .append(statusText(check.status())).append("  ").append(check.detail()).append('\n'));
        current.issues().forEach(issue -> text.append('\n').append(issue.title()).append("  ")
                .append(issue.path()).append('\n').append(issue.detail()).append('\n'));
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text.toString()), null);
            copy.setText("已复制");
        } catch (IllegalStateException error) {
            copy.setText("剪贴板占用");
        }
    }

    private static String statusText(Status status) {
        return switch (status) {
            case PASS -> "通过";
            case ISSUE -> "有问题";
            case WARNING -> "需确认";
            case INCOMPLETE -> "未完成";
        };
    }

    private static Color tint(Status status) {
        return switch (status) {
            case PASS -> WorkbenchStyle.SUCCESS_SOFT;
            case ISSUE -> WorkbenchStyle.DANGER_SOFT;
            case WARNING -> WorkbenchStyle.WARNING_SOFT;
            case INCOMPLETE -> WorkbenchStyle.ACCENT_SOFT;
        };
    }

    private static Color ink(Status status) {
        return switch (status) {
            case PASS -> WorkbenchStyle.SUCCESS;
            case ISSUE -> WorkbenchStyle.DANGER;
            case WARNING -> WorkbenchStyle.WARNING;
            case INCOMPLETE -> WorkbenchStyle.ACCENT_DARK;
        };
    }

    private static final class IssueRow implements ListCellRenderer<Issue> {
        private final JPanel row = new JPanel(new BorderLayout(8, 0)) {
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D layer = (Graphics2D) graphics.create();
                layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                layer.setColor(getBackground());
                layer.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 12, 12);
                if (Boolean.TRUE.equals(getClientProperty("selected"))) {
                    layer.setColor(WorkbenchStyle.ACCENT);
                    layer.fillRoundRect(1, 9, 3, getHeight() - 18, 3, 3);
                } else {
                    layer.setColor(WorkbenchStyle.BORDER);
                    layer.drawLine(9, getHeight() - 1, getWidth() - 8, getHeight() - 1);
                }
                layer.dispose();
            }
        };
        private final JLabel icon = new JLabel();
        private final JLabel title = WorkbenchStyle.label("", 13, true, WorkbenchStyle.INK);
        private final JLabel path = WorkbenchStyle.label("", 11, false, WorkbenchStyle.MUTED);
        private final CardLayout kinds = new CardLayout();
        private final JPanel action = new JPanel(new GridBagLayout());
        private final JPanel tags = new JPanel(kinds);
        private final Icon fixIcon = WorkbenchStyle.icon(Symbol.SCAN, 17, WorkbenchStyle.ACCENT_DARK);
        private final Icon missingIcon = WorkbenchStyle.icon(Symbol.FILE, 17, WorkbenchStyle.WARNING);
        private final Icon reviewIcon = WorkbenchStyle.icon(Symbol.INFO, 17, WorkbenchStyle.MUTED);

        private IssueRow() {
            JPanel labels = Appearance.column();
            labels.add(title);
            labels.add(Box.createVerticalStrut(3));
            labels.add(path);
            row.add(icon, BorderLayout.WEST);
            row.add(labels, BorderLayout.CENTER);
            row.add(action, BorderLayout.EAST);
            row.setOpaque(false);
            row.setBorder(BorderFactory.createEmptyBorder(9, 11, 7, 9));
            action.setOpaque(false);
            tags.setOpaque(false);
            tags.add(WorkbenchStyle.pill("可修复", WorkbenchStyle.ACCENT_DARK, WorkbenchStyle.SURFACE), "fix");
            tags.add(WorkbenchStyle.pill("需补交", WorkbenchStyle.WARNING, WorkbenchStyle.WARNING_SOFT), "missing");
            tags.add(WorkbenchStyle.pill("需确认", WorkbenchStyle.MUTED, WorkbenchStyle.CANVAS), "review");
            action.add(tags);
            icon.setPreferredSize(new Dimension(23, 24));
            icon.setHorizontalAlignment(SwingConstants.CENTER);
            labels.setMinimumSize(new Dimension(50, 20));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Issue> list, Issue issue, int index,
                                                      boolean selected, boolean cellHasFocus) {
            row.setBackground(selected ? WorkbenchStyle.ACCENT_SOFT : LIST_BACKGROUND);
            row.putClientProperty("selected", selected);
            title.setText(issue.title());
            path.setText(issue.path());
            boolean fixable = issue.repair() != null;
            boolean missing = !issue.supplementPath().isEmpty();
            icon.setIcon(fixable ? fixIcon : missing ? missingIcon : reviewIcon);
            kinds.show(tags, fixable ? "fix" : missing ? "missing" : "review");
            return row;
        }
    }

    private static final class StateIllustration extends JComponent {
        private static final long serialVersionUID = 1L;
        private Status status = Status.INCOMPLETE;

        private StateIllustration() {
            Dimension size = new Dimension(105, 83);
            setPreferredSize(size);
            setMaximumSize(size);
            setMinimumSize(size);
        }

        private void setStatus(Status status) {
            this.status = status;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D layer = (Graphics2D) graphics.create();
            layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int left = (getWidth() - 105) / 2;
            int top = (getHeight() - 83) / 2;
            layer.translate(left, top);
            layer.setColor(tint(status));
            layer.fillOval(10, 1, 81, 80);
            layer.setColor(WorkbenchStyle.BORDER);
            layer.setStroke(new BasicStroke(1));
            layer.drawOval(3, 24, 7, 7);
            layer.drawOval(90, 55, 7, 7);
            layer.drawLine(85, 13, 94, 13);
            layer.drawLine(89, 9, 89, 17);
            layer.setColor(WorkbenchStyle.SURFACE);
            layer.fillRoundRect(27, 16, 49, 50, 14, 14);
            layer.setColor(WorkbenchStyle.BORDER);
            layer.drawRoundRect(27, 16, 49, 50, 14, 14);
            WorkbenchStyle.icon(Symbol.ARCHIVE, 25, ink(status)).paintIcon(this, layer, 39, 27);
            layer.setColor(ink(status));
            layer.fillOval(65, 52, 23, 23);
            Symbol badge = switch (status) {
                case PASS -> Symbol.CHECK;
                case ISSUE -> Symbol.ALERT;
                default -> Symbol.SCAN;
            };
            WorkbenchStyle.icon(badge, 14, Color.WHITE).paintIcon(this, layer, 70, 57);
            layer.dispose();
        }
    }
}
