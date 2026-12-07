package cn.zipchecker.desktop;

import cn.zipchecker.core.ManifestInput;
import cn.zipchecker.core.SubmissionInspector;
import cn.zipchecker.core.SubmissionRepair;
import cn.zipchecker.core.SubmissionReport;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Repair;
import cn.zipchecker.desktop.WorkbenchStyle.ButtonKind;
import cn.zipchecker.desktop.WorkbenchStyle.Symbol;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.plaf.basic.BasicTabbedPaneUI;

final class SubmissionWorkbench extends JFrame {
    private static final long serialVersionUID = 1L;
    private static final String HELP = "每行写一个相对路径。外层目录有固定名称时，可写在第一行。\n\n"
            + "根目录: 03_项目名\n"
            + "project/README.md\n"
            + "project/docs/DESIGN.docx\n"
            + "release/RELEASE.md\n"
            + "可选: project/examples/\n\n"
            + "文件可以附上原件的 SHA-256，写成「路径 | 64 位摘要」。"
            + "清单支持 UTF-8 的 TXT、Markdown 和 CSV。包内清单可命名为材料清单.txt。";

    private final JFrame launcher = new JFrame("提交包体检器");
    private final boolean elevated = WindowsIntegrity.isElevated();
    private final JLabel zipName = WorkbenchStyle.label(elevated ? "选择待检查的 ZIP" : "拖入 ZIP 到这里",
            17, true, WorkbenchStyle.INK);
    private final JLabel zipFolder = WorkbenchStyle.label("在本机读取与检查", 12, false, WorkbenchStyle.MUTED);
    private final JLabel embeddedName = WorkbenchStyle.label("自动查找包内清单", 12, false, WorkbenchStyle.INK);
    private final JLabel externalName = WorkbenchStyle.label("还未选择清单文件", 12, false, WorkbenchStyle.MUTED);
    private final JLabel notice = WorkbenchStyle.label("", 13, false, WorkbenchStyle.MUTED);
    private final JLabel savedLabel = WorkbenchStyle.label("", 12, false, WorkbenchStyle.SUCCESS);
    private final JTextArea pasted = new JTextArea(3, 20);
    private final JTabbedPane manifestTabs = new JTabbedPane();
    private final JProgressBar progress = new JProgressBar();
    private final JButton openZip = WorkbenchStyle.button("选择 ZIP", ButtonKind.SECONDARY, this::chooseArchive);
    private final JButton selectManifest = WorkbenchStyle.button("选择清单",
            ButtonKind.SECONDARY, this::chooseManifest);
    private final JButton selectEmbedded = WorkbenchStyle.button("从包内选择",
            ButtonKind.SECONDARY, this::chooseEmbedded);
    private final JButton clearEmbedded = WorkbenchStyle.button("恢复自动查找", ButtonKind.QUIET, this::resetEmbedded);
    private final JButton check = WorkbenchStyle.button("开始检查", ButtonKind.PRIMARY, this::checkArchive);
    private final JButton folder = WorkbenchStyle.button("打开保存位置", ButtonKind.QUIET, this::openSavedFolder);
    private final SubmissionResults results = new SubmissionResults(
            this::applyRepair, this::supplyFile, this::repairAll);

    private Path archive;
    private Path external;
    private Path lastSaved;
    private String embedded = "";
    private ManifestInput inspectedInput;
    private SubmissionReport current;
    private boolean busy;
    private final Path pluginDirectory;

    SubmissionWorkbench(Path pluginDirectory) {
        super("提交包体检器");
        this.pluginDirectory = pluginDirectory;
        BufferedImage windowMark = createWindowMark();
        setIconImage(windowMark);
        launcher.setIconImage(windowMark);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeApplication();
            }
        });
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1080, screen.width), Math.min(755, screen.height));
        setMinimumSize(new Dimension(Math.min(745, screen.width), Math.min(545, screen.height)));
        setLocationRelativeTo(null);

        JPanel base = new JPanel(new BorderLayout());
        base.setBackground(WorkbenchStyle.CANVAS);
        base.add(headerWithLaunchNotice(), BorderLayout.NORTH);
        JPanel work = new JPanel(new BorderLayout(17, 0));
        work.setOpaque(false);
        work.setBorder(BorderFactory.createEmptyBorder(16, 19, 11, 19));
        work.add(sidebar(), BorderLayout.WEST);
        work.add(results, BorderLayout.CENTER);
        base.add(work, BorderLayout.CENTER);
        base.add(buildFooter(), BorderLayout.SOUTH);
        setContentPane(base);

        getRootPane().setDefaultButton(check);
        ArchiveDrop drop = new ArchiveDrop();
        setTransferHandler(drop);
        base.setTransferHandler(drop);
        configureLauncher(drop, screen);
        refreshActions();
    }

    private JPanel headerWithLaunchNotice() {
        JPanel header = buildHeader();
        if (!elevated) {
            return header;
        }
        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        JLabel notice = WorkbenchStyle.label("当前以管理员权限运行，拖放可能受限。请全部解压后普通双击程序，或点击「选择 ZIP」。",
                12, true, WorkbenchStyle.WARNING);
        notice.setIcon(WorkbenchStyle.icon(Symbol.ALERT, 16, WorkbenchStyle.WARNING));
        notice.setIconTextGap(8);
        notice.setOpaque(true);
        notice.setBackground(WorkbenchStyle.WARNING_SOFT);
        notice.setBorder(BorderFactory.createEmptyBorder(6, 19, 6, 19));
        top.add(notice, BorderLayout.SOUTH);
        return top;
    }

    private JPanel buildHeader() {
        JPanel header = WorkbenchStyle.gradientPanel(WorkbenchStyle.NIGHT, WorkbenchStyle.NIGHT_EDGE, null, 0);
        header.setLayout(new BorderLayout(12, 0));
        header.setBorder(BorderFactory.createEmptyBorder(14, 21, 14, 21));
        JLabel brand = WorkbenchStyle.glyph(Symbol.ARCHIVE, 24, 43,
                WorkbenchStyle.ON_NIGHT, new Color(0x284A44));
        header.add(brand, BorderLayout.WEST);
        JPanel titles = Appearance.column();
        titles.add(WorkbenchStyle.label("提交包体检器", 23, true, WorkbenchStyle.ON_NIGHT));
        titles.add(Box.createVerticalStrut(3));
        titles.add(WorkbenchStyle.label("核对清单，检查并修复交付 ZIP", 12, false, WorkbenchStyle.ON_NIGHT_MUTED));
        header.add(titles, BorderLayout.CENTER);
        JPanel actions = Appearance.transparent();
        actions.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 3));
        JButton collapse = WorkbenchStyle.button("收起为悬浮窗", ButtonKind.ON_DARK, this::showLauncher);
        collapse.setIcon(WorkbenchStyle.icon(Symbol.MINIMIZE, 15, WorkbenchStyle.ON_NIGHT_MUTED));
        actions.add(collapse);
        header.add(actions, BorderLayout.EAST);
        return header;
    }

    private JPanel sidebar() {
        JPanel stack = Appearance.column();
        stack.add(zipCard());
        stack.add(Box.createVerticalStrut(12));
        stack.add(manifestCard());
        JPanel side = new SidebarContent();
        side.add(stack, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(side) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(300, side.getPreferredSize().height);
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        WorkbenchStyle.styleScrollbars(scroll);
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel rail = Appearance.column();
        rail.add(scroll);
        rail.add(Box.createVerticalStrut(12));
        check.setIcon(WorkbenchStyle.icon(Symbol.SCAN, 17, Color.WHITE));
        check.setDisabledIcon(WorkbenchStyle.icon(Symbol.SCAN, 17, WorkbenchStyle.MUTED));
        check.setAlignmentX(Component.LEFT_ALIGNMENT);
        check.setMaximumSize(new Dimension(Integer.MAX_VALUE, check.getPreferredSize().height));
        rail.add(check);
        return rail;
    }

    private JPanel zipCard() {
        JPanel card = WorkbenchStyle.panel(WorkbenchStyle.SURFACE, WorkbenchStyle.BORDER, 16);
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setBorder(BorderFactory.createEmptyBorder(12, 13, 12, 13));
        card.add(WorkbenchStyle.label("待检测的压缩包", 14, true, WorkbenchStyle.INK), BorderLayout.NORTH);

        JPanel dropZone = WorkbenchStyle.dashedPanel(WorkbenchStyle.ACCENT_SOFT, new Color(0x9ABFB0), 12);
        dropZone.setLayout(new BorderLayout(0, 9));
        dropZone.setBorder(BorderFactory.createEmptyBorder(10, 10, 9, 10));
        JPanel information = Appearance.transparent();
        information.setLayout(new BorderLayout(9, 0));
        JLabel mark = WorkbenchStyle.glyph(Symbol.ARCHIVE, 21, 37, WorkbenchStyle.ACCENT_DARK, Color.WHITE);
        information.add(mark, BorderLayout.WEST);
        JPanel captions = Appearance.column();
        captions.add(zipName);
        captions.add(Box.createVerticalStrut(3));
        captions.add(zipFolder);
        information.add(captions, BorderLayout.CENTER);
        dropZone.add(information, BorderLayout.CENTER);
        openZip.setIcon(WorkbenchStyle.icon(Symbol.UPLOAD, 15, WorkbenchStyle.ACCENT_DARK));
        dropZone.add(openZip, BorderLayout.SOUTH);
        card.add(dropZone, BorderLayout.CENTER);

        ArchiveDrop drop = new ArchiveDrop();
        for (JComponent target : List.of(card, dropZone, information, mark, captions, zipName, zipFolder, openZip)) {
            target.setTransferHandler(drop);
        }
        return card;
    }

    private JPanel manifestCard() {
        JPanel card = WorkbenchStyle.panel(WorkbenchStyle.SURFACE, WorkbenchStyle.BORDER, 16);
        card.setLayout(new BorderLayout(0, 5));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        JPanel heading = Appearance.transparent();
        heading.setLayout(new BorderLayout(3, 0));
        heading.add(WorkbenchStyle.label("材料清单", 14, true, WorkbenchStyle.INK), BorderLayout.CENTER);
        JButton format = WorkbenchStyle.button("查看格式", ButtonKind.QUIET, this::showHelp);
        format.setIcon(WorkbenchStyle.icon(Symbol.INFO, 14, WorkbenchStyle.ACCENT_DARK));
        heading.add(format, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        manifestTabs.setUI(new ManifestTabsUI());
        manifestTabs.setOpaque(false);
        manifestTabs.setFont(WorkbenchStyle.font(12, true));
        manifestTabs.setForeground(WorkbenchStyle.INK);
        manifestTabs.addTab("包内", WorkbenchStyle.icon(Symbol.ARCHIVE, 13, WorkbenchStyle.MUTED), embeddedPanel());
        manifestTabs.addTab("单独文件", WorkbenchStyle.icon(Symbol.FILE, 13, WorkbenchStyle.MUTED), externalPanel());
        manifestTabs.addTab("粘贴文字", WorkbenchStyle.icon(Symbol.TEXT, 13, WorkbenchStyle.MUTED), pastePanel());
        manifestTabs.addChangeListener(event -> inputsChanged());
        card.add(manifestTabs, BorderLayout.CENTER);
        return card;
    }

    private JPanel embeddedPanel() {
        JPanel panel = Appearance.inset(5, 1, 1, 1);
        panel.setLayout(new BorderLayout(0, 5));
        embeddedName.setIcon(WorkbenchStyle.icon(Symbol.LIST, 14, WorkbenchStyle.ACCENT));
        panel.add(embeddedName, BorderLayout.CENTER);
        JPanel buttons = Appearance.transparent();
        buttons.setLayout(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.add(selectEmbedded);
        buttons.add(clearEmbedded);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel externalPanel() {
        JPanel panel = Appearance.inset(5, 1, 1, 1);
        panel.setLayout(new BorderLayout(0, 5));
        externalName.setIcon(WorkbenchStyle.icon(Symbol.FILE, 14, WorkbenchStyle.ACCENT));
        panel.add(externalName, BorderLayout.CENTER);
        panel.add(selectManifest, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel pastePanel() {
        JPanel panel = Appearance.inset(3, 1, 0, 1);
        panel.setLayout(new BorderLayout());
        pasted.setFont(WorkbenchStyle.font(13, false));
        pasted.setForeground(WorkbenchStyle.INK);
        pasted.setBackground(WorkbenchStyle.SURFACE);
        pasted.setCaretColor(WorkbenchStyle.ACCENT_DARK);
        pasted.setLineWrap(true);
        pasted.setWrapStyleWord(false);
        pasted.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 6));
        pasted.getAccessibleContext().setAccessibleName("材料清单文字");
        pasted.setToolTipText("每行填写一个文件路径");
        pasted.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                inputsChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                inputsChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                inputsChanged();
            }
        });
        JScrollPane scroll = new JScrollPane(pasted);
        scroll.setBorder(BorderFactory.createLineBorder(WorkbenchStyle.BORDER, 1, true));
        WorkbenchStyle.styleScrollbars(scroll);
        panel.add(scroll);
        return panel;
    }

    private JPanel buildFooter() {
        JPanel footer = new JPanel();
        footer.setLayout(new BorderLayout(10, 0));
        footer.setBackground(WorkbenchStyle.SURFACE);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, WorkbenchStyle.BORDER),
                BorderFactory.createEmptyBorder(5, 19, 5, 19)));
        JPanel lines = Appearance.column();
        lines.add(notice);
        lines.add(savedLabel);
        savedLabel.setVisible(false);
        footer.add(lines, BorderLayout.CENTER);
        JPanel actions = Appearance.transparent();
        actions.setLayout(new FlowLayout(FlowLayout.RIGHT, 9, 0));
        progress.setPreferredSize(new Dimension(98, 7));
        progress.setForeground(WorkbenchStyle.ACCENT);
        progress.setBackground(WorkbenchStyle.ACCENT_SOFT);
        progress.setBorderPainted(false);
        progress.setIndeterminate(true);
        progress.getAccessibleContext().setAccessibleName("当前操作进度");
        actions.add(progress);
        actions.add(folder);
        footer.add(actions, BorderLayout.EAST);
        return footer;
    }

    private void configureLauncher(TransferHandler drop, Rectangle screen) {
        launcher.setUndecorated(true);
        launcher.setType(Window.Type.UTILITY);
        launcher.setAlwaysOnTop(true);
        launcher.setBackground(WorkbenchStyle.NIGHT);
        launcher.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        launcher.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeApplication();
            }
        });

        JPanel tile = WorkbenchStyle.gradientPanel(WorkbenchStyle.NIGHT, WorkbenchStyle.NIGHT_EDGE,
                new Color(0x385951), 25);
        tile.setLayout(new BorderLayout(5, 0));
        tile.setBorder(BorderFactory.createEmptyBorder(7, 8, 7, 10));
        String launchHint = elevated ? "展开后选择 ZIP" : "展开工作台 · 拖入 ZIP";
        JButton open = new JButton("<html><b>提交包体检器</b><br><span style='font-size:9pt;color:#B8CCC7'>"
                + launchHint + "</span></html>");
        open.setHorizontalAlignment(SwingConstants.LEFT);
        open.setFont(WorkbenchStyle.font(14, false));
        open.setForeground(WorkbenchStyle.ON_NIGHT);
        open.setContentAreaFilled(false);
        open.setBorder(BorderFactory.createEmptyBorder(4, 5, 4, 5));
        open.setIcon(WorkbenchStyle.icon(Symbol.ARCHIVE, 22, new Color(0xA9E5CE)));
        open.setIconTextGap(10);
        open.getAccessibleContext().setAccessibleName("展开提交包体检器");
        LauncherDrag drag = new LauncherDrag(open);
        open.addMouseListener(drag);
        open.addMouseMotionListener(drag);
        open.addActionListener(event -> {
            if (!drag.moving) {
                showWorkbench();
            }
        });

        JButton exit = WorkbenchStyle.button("", ButtonKind.ON_DARK, this::closeApplication);
        exit.setIcon(WorkbenchStyle.icon(Symbol.CLOSE, 13, WorkbenchStyle.ON_NIGHT_MUTED));
        exit.setBorder(BorderFactory.createEmptyBorder(7, 7, 7, 7));
        exit.setPreferredSize(new Dimension(29, 29));
        exit.setToolTipText("退出");
        exit.getAccessibleContext().setAccessibleName("退出提交包体检器");
        JPanel close = Appearance.transparent();
        close.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 5));
        close.add(exit);
        tile.add(open, BorderLayout.CENTER);
        tile.add(close, BorderLayout.EAST);
        launcher.setContentPane(tile);
        launcher.getRootPane().setDefaultButton(open);
        launcher.setTransferHandler(drop);
        tile.setTransferHandler(drop);
        open.setTransferHandler(drop);
        close.setTransferHandler(drop);
        exit.setTransferHandler(drop);
        launcher.pack();
        GraphicsDevice display = launcher.getGraphicsConfiguration().getDevice();
        if (display.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
            launcher.setShape(new RoundRectangle2D.Float(0, 0, launcher.getWidth(), launcher.getHeight(), 50, 50));
        }
        launcher.setLocation(screen.x + screen.width - launcher.getWidth() - 28,
                screen.y + screen.height - launcher.getHeight() - 50);
    }

    void showLauncher() {
        setVisible(false);
        launcher.setVisible(true);
    }

    private void showWorkbench() {
        launcher.setVisible(false);
        setVisible(true);
        if ((getExtendedState() & ICONIFIED) != 0) {
            setExtendedState(getExtendedState() & ~ICONIFIED);
        }
        toFront();
    }

    private void closeApplication() {
        if (busy) {
            openWithMessage("文件正在处理，请等待操作完成。");
            return;
        }
        launcher.dispose();
        dispose();
    }

    void openWithMessage(String text) {
        showWorkbench();
        message(text, true);
    }

    void openArchive(Path path) {
        showWorkbench();
        if (busy) {
            message("文件正在处理，请稍后再选择 ZIP。", true);
            return;
        }
        if (!matches(path, "zip") || !Files.isRegularFile(path)) {
            message("请选择一个可读取的 ZIP 文件。", true);
            return;
        }
        Path selected = path.toAbsolutePath().normalize();
        if (!selected.equals(archive)) {
            embedded = "";
            lastSaved = null;
            savedLabel.setVisible(false);
        }
        archive = selected;
        updateArchiveLabels();
        inputsChanged();
    }

    private void updateArchiveLabels() {
        setLocatedText(zipName, archive.getFileName().toString());
        setLocatedText(zipFolder, archive.getParent().toString());
        setLocatedText(embeddedName, embedded.isEmpty() ? "自动查找包内清单" : embedded);
    }

    private void chooseArchive() {
        JFileChooser chooser = fileChooser("选择待检测 ZIP", new FileNameExtensionFilter("ZIP 压缩包", "zip"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openArchive(chooser.getSelectedFile().toPath());
        }
    }

    private void chooseManifest() {
        JFileChooser chooser = fileChooser("选择材料清单",
                new FileNameExtensionFilter("文本清单（TXT、MD、CSV）", "txt", "md", "csv"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            setExternal(chooser.getSelectedFile().toPath());
        }
    }

    private void setExternal(Path file) {
        external = file.toAbsolutePath().normalize();
        setLocatedText(externalName, external.getFileName().toString());
        externalName.setToolTipText(external.toString());
        externalName.setForeground(WorkbenchStyle.INK);
        manifestTabs.setSelectedIndex(1);
        inputsChanged();
    }

    private void chooseEmbedded() {
        Path selectedArchive = archive;
        run("正在读取包内清单…", () -> SubmissionInspector.embeddedCandidates(selectedArchive), candidates -> {
            if (candidates.isEmpty()) {
                message("包内没有可选择的文本清单。可提供单独文件或粘贴文字。", true);
                return;
            }
            JComboBox<String> entries = new JComboBox<>(candidates.toArray(String[]::new));
            entries.setPreferredSize(new Dimension(430, 28));
            entries.getAccessibleContext().setAccessibleName("可用的包内清单");
            if (!embedded.isEmpty()) {
                entries.setSelectedItem(embedded);
            }
            if (!isShowing()) {
                showWorkbench();
            }
            String[] choices = {"选用清单", "取消"};
            if (JOptionPane.showOptionDialog(this, entries, "选择包内清单",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]) == 0) {
                embedded = (String) entries.getSelectedItem();
                setLocatedText(embeddedName, embedded);
                inputsChanged();
            } else {
                message("", false);
            }
        });
    }

    private void resetEmbedded() {
        embedded = "";
        setLocatedText(embeddedName, "自动查找包内清单");
        inputsChanged();
    }

    private void showHelp() {
        JTextArea example = WorkbenchStyle.text(HELP, 13, WorkbenchStyle.INK);
        example.setColumns(38);
        JOptionPane.showMessageDialog(this, example, "材料清单格式", JOptionPane.PLAIN_MESSAGE);
    }

    private void inputsChanged() {
        current = null;
        inspectedInput = null;
        results.reset(archive == null ? "选择 ZIP 和材料清单后开始检查。"
                : "确认材料清单来源，然后点击「开始检查」。");
        message("", false);
        refreshActions();
    }

    private void checkArchive() {
        if (busy || archive == null) {
            return;
        }
        switch (manifestTabs.getSelectedIndex()) {
            case 0 -> inspect(archive, ManifestInput.embedded(embedded));
            case 1 -> {
                if (external != null) {
                    inspect(archive, ManifestInput.file(external));
                }
            }
            case 2 -> {
                if (!pasted.getText().isBlank()) {
                    inspect(archive, ManifestInput.text(pasted.getText()));
                }
            }
            default -> throw new IllegalStateException("Unknown manifest tab");
        }
    }

    private void inspect(Path selected, ManifestInput input) {
        current = null;
        inspectedInput = null;
        results.reset("正在检查压缩包和材料清单…");
        run("正在检查…", () -> SubmissionInspector.inspect(selected, input, pluginDirectory), report -> {
            current = report;
            inspectedInput = input;
            results.show(report);
            message("检查完成。", false);
        });
    }

    private void applyRepair(Issue issue) {
        if (current == null || issue.repair() == null || busy) {
            return;
        }
        export(issue, null);
    }

    private void supplyFile(Issue issue) {
        if (current == null || issue.supplementPath().isEmpty() || busy) {
            return;
        }
        boolean directory = issue.supplementPath().endsWith("/");
        JFileChooser chooser = fileChooser(directory ? "选择要补入的目录" : "选择要补入的文件", null);
        if (directory) {
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            export(issue, chooser.getSelectedFile().toPath());
        }
    }

    private void export(Issue issue, Path replacement) {
        SubmissionReport snapshot = current;
        ManifestInput input = inspectedInput;
        if (!confirm(issue, replacement)) {
            return;
        }
        Path destination = chooseDestination();
        if (destination == null) {
            return;
        }
        run("正在生成修复版 ZIP…", () -> SubmissionRepair.export(snapshot, issue, replacement, destination),
                output -> finished(output, snapshot, input, replacement == null ? issue.repair() : null));
    }

    private void repairAll() {
        SubmissionReport snapshot = current;
        if (snapshot == null || busy) {
            return;
        }
        SubmissionReport.Repair merged;
        try {
            merged = SubmissionRepair.mergedRepair(snapshot);
        } catch (IOException error) {
            message(error.getMessage(), true);
            return;
        }
        if (!confirmAll(merged)) {
            return;
        }
        Path destination = chooseDestination();
        if (destination == null) {
            return;
        }
        ManifestInput input = inspectedInput;
        run("正在生成修复版 ZIP…", () -> SubmissionRepair.exportAll(snapshot, destination),
                output -> finished(output, snapshot, input, merged));
    }

    private void finished(Path output, SubmissionReport snapshot, ManifestInput input,
                          SubmissionReport.Repair repair) {
        lastSaved = output;
        setLocatedText(savedLabel, "已另存为 " + output.getFileName());
        savedLabel.setToolTipText(output.toString());
        savedLabel.setVisible(true);
        archive = output;
        ManifestInput next = input;
        if (input != null && input.kind() == ManifestInput.Kind.EMBEDDED) {
            embedded = snapshot.manifestSource();
            if (repair != null) {
                for (Map.Entry<String, String> move : repair.moves().entrySet()) {
                    if (embedded.equals(move.getKey())) {
                        embedded = move.getValue();
                        break;
                    }
                }
            }
            next = ManifestInput.embedded(embedded);
        }
        updateArchiveLabels();
        inspect(output, next);
    }

    private boolean confirmAll(SubmissionReport.Repair merged) {
        StringBuilder preview = new StringBuilder();
        merged.moves().entrySet().stream().limit(8)
                .forEach(move -> preview.append(move.getKey()).append(" → ").append(move.getValue()).append('\n'));
        if (merged.moves().size() > 8) {
            preview.append("… 共改名 ").append(merged.moves().size()).append(" 项\n");
        }
        merged.removals().stream().limit(8)
                .forEach(path -> preview.append("移出 ").append(path).append('\n'));
        if (merged.removals().size() > 8) {
            preview.append("… 共移出 ").append(merged.removals().size()).append(" 项\n");
        }
        JPanel content = Appearance.column();
        content.add(WorkbenchStyle.label("一键修复可自动处理的问题", 16, true, WorkbenchStyle.INK));
        content.add(Box.createVerticalStrut(8));
        JTextArea text = WorkbenchStyle.text(preview.toString().strip(), 13, WorkbenchStyle.INK);
        text.setColumns(44);
        JPanel box = WorkbenchStyle.panel(WorkbenchStyle.SUBTLE, WorkbenchStyle.BORDER, 10);
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        box.setLayout(new BorderLayout());
        box.setBorder(BorderFactory.createEmptyBorder(10, 11, 10, 11));
        box.add(text);
        content.add(box);
        content.add(Box.createVerticalStrut(9));
        content.add(WorkbenchStyle.label("修复结果将另存为新的 ZIP，并自动复查。", 12, false, WorkbenchStyle.MUTED));
        String[] buttons = {"确认并选择保存位置", "取消"};
        return JOptionPane.showOptionDialog(this, content, "确认一键修复",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, buttons, buttons[0]) == 0;
    }

    private boolean confirm(Issue issue, Path replacement) {
        String kind = issue.supplementPath().endsWith("/") ? "目录 " : "文件 ";
        String description = replacement == null
                ? repairPreview(issue)
                : "用本地" + kind + replacement.getFileName() + "\n补入 " + issue.supplementPath();
        JPanel content = Appearance.column();
        content.add(WorkbenchStyle.label(issue.title(), 16, true, WorkbenchStyle.INK));
        content.add(Box.createVerticalStrut(8));
        JTextArea preview = WorkbenchStyle.text(description, 13, WorkbenchStyle.INK);
        preview.setColumns(44);
        JPanel paths = WorkbenchStyle.panel(WorkbenchStyle.SUBTLE, WorkbenchStyle.BORDER, 10);
        paths.setAlignmentX(Component.LEFT_ALIGNMENT);
        paths.setLayout(new BorderLayout());
        paths.setBorder(BorderFactory.createEmptyBorder(10, 11, 10, 11));
        paths.add(preview);
        content.add(paths);
        content.add(Box.createVerticalStrut(9));
        content.add(WorkbenchStyle.label("修复结果将另存为新的 ZIP。", 12, false, WorkbenchStyle.MUTED));
        String[] buttons = {"确认并选择保存位置", "取消"};
        return JOptionPane.showOptionDialog(this, content, "确认本次修改",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, buttons, buttons[0]) == 0;
    }

    private static String repairPreview(Issue issue) {
        StringBuilder text = new StringBuilder();
        issue.repair().moves().entrySet().stream().limit(3)
                .forEach(move -> text.append(move.getKey()).append(" → ").append(move.getValue()).append('\n'));
        if (issue.repair().moves().size() > 3) {
            text.append("共移动 ").append(issue.repair().moves().size()).append(" 项\n");
        }
        issue.repair().removals().stream().limit(3)
                .forEach(path -> text.append("移出 ").append(path).append('\n'));
        if (issue.repair().removals().size() > 3) {
            text.append("共移出 ").append(issue.repair().removals().size()).append(" 项\n");
        }
        return text.toString().strip();
    }

    private Path chooseDestination() {
        JFileChooser chooser = fileChooser("另存修复版 ZIP", new FileNameExtensionFilter("ZIP 压缩包", "zip"));
        String file = archive.getFileName().toString();
        String stem = file.substring(0, file.length() - 4);
        Path suggested = archive.resolveSibling(stem + "（修复版）.zip");
        for (int attempt = 2; Files.exists(suggested); attempt++) {
            suggested = archive.resolveSibling(stem + "（修复版 " + attempt + "）.zip");
        }
        chooser.setSelectedFile(suggested.toFile());
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        Path selected = chooser.getSelectedFile().toPath();
        return matches(selected, "zip") ? selected : selected.resolveSibling(selected.getFileName() + ".zip");
    }

    private JFileChooser fileChooser(String title, FileNameExtensionFilter filter) {
        JFileChooser chooser = new JFileChooser(archive == null ? null : archive.getParent().toFile());
        chooser.setDialogTitle(title);
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (filter != null) {
            chooser.setFileFilter(filter);
            chooser.setAcceptAllFileFilterUsed(false);
        }
        return chooser;
    }

    private void openSavedFolder() {
        try {
            Desktop.getDesktop().open(lastSaved.getParent().toFile());
        } catch (IOException | UnsupportedOperationException error) {
            message("无法打开文件夹。保存路径显示在底部。", true);
        }
    }

    private void refreshActions() {
        boolean idle = !busy;
        openZip.setEnabled(idle);
        selectManifest.setEnabled(idle);
        selectEmbedded.setEnabled(idle && archive != null);
        clearEmbedded.setEnabled(idle && !embedded.isEmpty());
        pasted.setEditable(idle);
        manifestTabs.setEnabled(idle);
        boolean manifestReady = switch (manifestTabs.getSelectedIndex()) {
            case 0 -> true;
            case 1 -> external != null;
            case 2 -> !pasted.getText().isBlank();
            default -> false;
        };
        check.setEnabled(idle && archive != null && manifestReady);
        check.setText(current == null ? "开始检查" : "重新检查");
        progress.setVisible(busy);
        folder.setVisible(lastSaved != null);
        results.enableEditing(idle && current != null);
    }

    private void message(String text, boolean warning) {
        setLocatedText(notice, text);
        notice.setForeground(warning ? WorkbenchStyle.DANGER : WorkbenchStyle.MUTED);
    }

    private static void setLocatedText(JLabel label, String text) {
        label.setText(text);
        label.setToolTipText(text.isEmpty() ? null : text);
    }

    private static boolean matches(Path file, String extension) {
        return file.getFileName() != null && file.getFileName().toString().toLowerCase(Locale.ROOT)
                .endsWith("." + extension);
    }

    private <T> void run(String status, IoTask<T> task, Consumer<T> success) {
        busy = true;
        refreshActions();
        message(status, false);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws IOException {
                return task.run();
            }

            @Override
            protected void done() {
                busy = false;
                try {
                    success.accept(get());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    showFailure("操作已中断，稍后可以重新尝试。");
                } catch (ExecutionException error) {
                    String issue = error.getCause().getMessage();
                    showFailure(issue == null || issue.isBlank() ? "操作未完成，请核对文件后重试。" : issue);
                } finally {
                    refreshActions();
                }
            }
        }.execute();
    }

    private void showFailure(String reason) {
        if (current == null) {
            results.showError(reason);
        }
        message(reason, true);
    }

    private static BufferedImage createWindowMark() {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D layer = image.createGraphics();
        layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        layer.setColor(WorkbenchStyle.NIGHT);
        layer.fillRoundRect(0, 0, 32, 32, 10, 10);
        WorkbenchStyle.icon(Symbol.ARCHIVE, 22, WorkbenchStyle.ON_NIGHT).paintIcon(null, layer, 5, 5);
        layer.dispose();
        return image;
    }

    @FunctionalInterface
    private interface IoTask<T> {
        T run() throws IOException;
    }

    private static final class ManifestTabsUI extends BasicTabbedPaneUI {
        @Override
        protected void installDefaults() {
            super.installDefaults();
            textIconGap = 4;
            tabInsets = new Insets(4, 5, 4, 5);
            selectedTabPadInsets = new Insets(0, 0, 0, 0);
            tabAreaInsets = new Insets(4, 4, 4, 4);
            contentBorderInsets = new Insets(6, 0, 0, 0);
        }

        @Override
        protected int calculateTabWidth(int tabPlacement, int tabIndex, FontMetrics metrics) {
            Insets insets = tabPane.getInsets();
            int available = tabPane.getWidth() - insets.left - insets.right
                    - tabAreaInsets.left - tabAreaInsets.right;
            return available > 0 ? available / tabPane.getTabCount()
                    : super.calculateTabWidth(tabPlacement, tabIndex, metrics);
        }

        @Override
        protected void paintTabArea(Graphics graphics, int tabPlacement, int selectedIndex) {
            Insets insets = tabPane.getInsets();
            Graphics2D layer = (Graphics2D) graphics.create();
            layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            layer.setColor(WorkbenchStyle.SUBTLE);
            int width = tabPane.getWidth() - insets.left - insets.right;
            int height = calculateTabAreaHeight(tabPlacement, runCount, maxTabHeight);
            layer.fillRoundRect(insets.left, insets.top, width, height, 12, 12);
            layer.setColor(WorkbenchStyle.BORDER);
            layer.drawRoundRect(insets.left, insets.top, width - 1, height - 1, 12, 12);
            layer.dispose();
            super.paintTabArea(graphics, tabPlacement, selectedIndex);
        }

        @Override
        protected void paintTabBackground(Graphics graphics, int tabPlacement, int tabIndex,
                                          int x, int y, int w, int h, boolean selected) {
            if (selected) {
                Graphics2D layer = (Graphics2D) graphics.create();
                layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                layer.setColor(WorkbenchStyle.ACCENT_SOFT);
                layer.fillRoundRect(x + 1, y, w - 2, h, 9, 9);
                layer.setColor(WorkbenchStyle.ACCENT);
                layer.drawRoundRect(x + 1, y, w - 3, h - 1, 9, 9);
                layer.dispose();
            }
        }

        @Override
        protected void paintTabBorder(Graphics graphics, int tabPlacement, int tabIndex,
                                      int x, int y, int w, int h, boolean selected) {
        }

        @Override
        protected void paintContentBorder(Graphics graphics, int tabPlacement, int selectedIndex) {
        }
    }

    private static final class SidebarContent extends JPanel implements Scrollable {
        private static final long serialVersionUID = 1L;

        private SidebarContent() {
            super(new BorderLayout());
            setOpaque(false);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 16);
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

    private final class LauncherDrag extends MouseAdapter {
        private final JButton open;
        private Point pressedAt;
        private Point origin;
        private boolean moving;

        private LauncherDrag(JButton open) {
            this.open = open;
        }

        @Override
        public void mousePressed(MouseEvent event) {
            pressedAt = event.getLocationOnScreen();
            origin = launcher.getLocation();
            moving = false;
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            if (pressedAt == null) {
                return;
            }
            Point point = event.getLocationOnScreen();
            if (moving || pressedAt.distance(point) >= 5) {
                moving = true;
                open.getModel().setArmed(false);
                launcher.setLocation(origin.x + point.x - pressedAt.x, origin.y + point.y - pressedAt.y);
            }
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            pressedAt = null;
            SwingUtilities.invokeLater(() -> moving = false);
        }
    }

    private final class ArchiveDrop extends TransferHandler {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean canImport(TransferSupport support) {
            if (busy || !support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                return false;
            }
            if (support.isDrop()) {
                if ((support.getSourceDropActions() & COPY) == 0) {
                    return false;
                }
                support.setDropAction(COPY);
            }
            return true;
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            try {
                Object data = support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                if (data instanceof List<?> files && files.size() == 1 && files.get(0) instanceof File file) {
                    // Keep the receiving window visible until the native drop has completed.
                    Path dropped = file.toPath();
                    SwingUtilities.invokeLater(() -> openArchive(dropped));
                } else {
                    SwingUtilities.invokeLater(() -> openWithMessage("每次检测一份 ZIP。请只拖入待检测的压缩包。"));
                }
                return true;
            } catch (IOException | UnsupportedFlavorException error) {
                SwingUtilities.invokeLater(() -> openWithMessage("无法读取拖入的 ZIP。请点击「选择 ZIP」重试。"));
                return false;
            }
        }
    }
}
