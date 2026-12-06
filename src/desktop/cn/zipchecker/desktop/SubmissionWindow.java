package cn.zipchecker.desktop;

import cn.zipchecker.api.Options;
import cn.zipchecker.core.Inspection;
import cn.zipchecker.core.InspectionEngine;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;

final class SubmissionWindow extends JFrame {
    private static final long serialVersionUID = 1L;
    private final Path pluginDirectory;
    private final ReportView report = new ReportView();
    private final JPanel fileCard = Appearance.surface(Appearance.WHITE, Appearance.LINE, false);
    private final JLabel fileName = Appearance.label("", 16, true, Appearance.TEXT);
    private final JLabel fileDetail = Appearance.label("", 12, false, Appearance.MUTED);
    private final JLabel message = Appearance.label("", 13, false, Appearance.ACCENT);
    private final JProgressBar progress = new JProgressBar();
    private final JButton referenceButton = Appearance.button("选择核对文件", false, this::chooseReference);
    private final JButton resetReference = Appearance.button("恢复发布记录核对", false, this::resetReference);
    private final JButton copyButton = Appearance.button("复制检查结果", false, this::copyReport);
    private final JButton folderButton = Appearance.button("打开 ZIP 所在文件夹", false, this::openZipFolder);
    private final JButton recheckButton = Appearance.button("复查当前 ZIP", true, this::recheck);
    private final JScrollPane scrollingResults = new JScrollPane(report);
    private Path currentZip;
    private Options options = Options.defaults();
    private Inspection lastReport;
    private Inspection previousInspection;
    private SwingWorker<Inspection, Void> active;

    SubmissionWindow(Path pluginDirectory) {
        super("提交包体检器");
        this.pluginDirectory = pluginDirectory;
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(720, 510));
        setSize(900, 714);
        setLocationRelativeTo(null);

        JPanel canvas = new JPanel(new BorderLayout(0, 12));
        canvas.setBorder(BorderFactory.createEmptyBorder(20, 24, 15, 24));
        canvas.setBackground(Appearance.BACKGROUND);
        canvas.add(createTop(), BorderLayout.NORTH);
        scrollingResults.setBorder(BorderFactory.createEmptyBorder());
        scrollingResults.setOpaque(false);
        scrollingResults.getViewport().setOpaque(false);
        scrollingResults.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollingResults.getVerticalScrollBar().setUnitIncrement(18);
        canvas.add(scrollingResults, BorderLayout.CENTER);
        canvas.add(createFooter(), BorderLayout.SOUTH);
        setContentPane(canvas);

        TransferHandler dropHandler = new ZipDrop();
        setTransferHandler(dropHandler);
        canvas.setTransferHandler(dropHandler);
        scrollingResults.getViewport().setTransferHandler(dropHandler);
        report.setTransferHandler(dropHandler);
        dropTarget.setTransferHandler(dropHandler);
        report.showEmpty();
        refreshActions();
    }

    private final JPanel dropTarget = Appearance.surface(Appearance.SOFT_BLUE,
            new java.awt.Color(0x7293DF), true);

    private JPanel createTop() {
        JPanel top = Appearance.column();
        JPanel heading = Appearance.transparent();
        heading.setLayout(new BorderLayout(12, 0));
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel headings = Appearance.column();
        headings.add(Appearance.label("提交包体检器", 27, true, Appearance.TEXT));
        headings.add(Appearance.label("上传前检查课程项目 ZIP", 13, false, Appearance.MUTED));
        heading.add(headings, BorderLayout.CENTER);
        JPanel settings = Appearance.transparent();
        settings.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 6));
        settings.add(Appearance.button("检查项目", false, this::showChecks));
        heading.add(settings, BorderLayout.EAST);
        top.add(heading);
        top.add(Box.createVerticalStrut(14));

        dropTarget.setLayout(new BorderLayout(16, 0));
        dropTarget.setBorder(BorderFactory.createEmptyBorder(15, 17, 15, 17));
        dropTarget.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel instructions = Appearance.column();
        instructions.add(Appearance.label("把作业 ZIP 拖到这里", 17, true, Appearance.TEXT));
        instructions.add(Box.createVerticalStrut(3));
        instructions.add(Appearance.label("在本机读取材料，保留原压缩包", 13, false, Appearance.MUTED));
        dropTarget.add(instructions, BorderLayout.CENTER);
        JPanel choose = Appearance.transparent();
        choose.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 3));
        JButton chooseButton = Appearance.button("选择 ZIP", true, this::chooseZip);
        choose.add(chooseButton);
        getRootPane().setDefaultButton(chooseButton);
        dropTarget.add(choose, BorderLayout.EAST);
        top.add(dropTarget);

        fileCard.setLayout(new BorderLayout(14, 0));
        fileCard.setBorder(BorderFactory.createEmptyBorder(11, 16, 11, 16));
        fileCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel names = Appearance.column();
        names.add(fileName);
        names.add(Box.createVerticalStrut(3));
        names.add(fileDetail);
        fileCard.add(names, BorderLayout.CENTER);
        progress.setPreferredSize(new Dimension(108, 8));
        progress.setForeground(Appearance.ACCENT);
        progress.setBorderPainted(false);
        progress.setIndeterminate(true);
        progress.getAccessibleContext().setAccessibleName("检查进度");
        JPanel indicator = Appearance.transparent();
        indicator.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 13));
        indicator.add(progress);
        fileCard.add(indicator, BorderLayout.EAST);
        JPanel fileSection = Appearance.inset(10, 0, 0, 0);
        fileSection.setLayout(new BorderLayout());
        fileSection.setAlignmentX(Component.LEFT_ALIGNMENT);
        fileSection.add(fileCard);
        top.add(fileSection);
        fileCard.setVisible(false);
        return top;
    }

    private JPanel createFooter() {
        JPanel footer = Appearance.column();
        JPanel firstRow = Appearance.transparent();
        firstRow.setLayout(new FlowLayout(FlowLayout.LEFT, 7, 2));
        firstRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        firstRow.add(referenceButton);
        firstRow.add(resetReference);
        footer.add(firstRow);
        JPanel secondRow = Appearance.transparent();
        secondRow.setLayout(new BorderLayout(8, 0));
        secondRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        secondRow.add(message, BorderLayout.CENTER);
        JPanel actions = Appearance.transparent();
        actions.setLayout(new FlowLayout(FlowLayout.RIGHT, 7, 0));
        actions.add(folderButton);
        actions.add(copyButton);
        actions.add(recheckButton);
        secondRow.add(actions, BorderLayout.EAST);
        footer.add(secondRow);
        return footer;
    }

    private void chooseZip() {
        JFileChooser chooser = fileChooser("选择作业 ZIP");
        chooser.setFileFilter(new FileNameExtensionFilter("ZIP 压缩包", "zip"));
        chooser.setAcceptAllFileFilterUsed(false);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            inspect(chooser.getSelectedFile().toPath());
        }
    }

    private JFileChooser fileChooser(String title) {
        JFileChooser chooser = new JFileChooser(
                currentZip == null ? null : currentZip.getParent().toFile());
        chooser.setDialogTitle(title);
        chooser.setApproveButtonText("选择");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        return chooser;
    }

    void inspect(Path path) {
        Path selected = path.toAbsolutePath().normalize();
        if (selected.getFileName() == null || Files.isDirectory(selected)
                || !selected.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            showMessage("请选择一个 ZIP 文件。");
            return;
        }
        if (!selected.equals(currentZip)) {
            options = Options.defaults();
            previousInspection = null;
        }
        if (active != null) {
            SwingWorker<Inspection, Void> previousWorker = active;
            active = null;
            previousWorker.cancel(true);
        }
        currentZip = selected;
        lastReport = null;
        fileName.setText(selected.getFileName().toString());
        fileName.setToolTipText(selected.getFileName().toString());
        fileDetail.setText(selected.getParent().toString());
        fileDetail.setToolTipText(selected.getParent().toString());
        fileCard.setVisible(true);
        showMessage("");
        report.showLoading();
        scrollingResults.getVerticalScrollBar().setValue(0);
        Options chosenOptions = options;

        active = new SwingWorker<>() {
            @Override
            protected Inspection doInBackground() throws IOException {
                return InspectionEngine.inspect(selected, pluginDirectory, chosenOptions);
            }

            @Override
            protected void done() {
                if (active != this) {
                    return;
                }
                try {
                    display(get());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    report.showError("检查已中断。可点「复查当前 ZIP」再次尝试。");
                } catch (ExecutionException error) {
                    String reason = error.getCause().getMessage();
                    report.showError(reason == null || reason.isBlank()
                            ? "读取 ZIP 失败。请确认文件存在并能打开，再重新检查。" : reason);
                } finally {
                    active = null;
                    refreshActions();
                    SwingUtilities.invokeLater(() ->
                            scrollingResults.getViewport().setViewPosition(new Point(0, 0)));
                }
            }
        };
        refreshActions();
        active.execute();
    }

    private void display(Inspection inspection) {
        lastReport = inspection;
        String detail = inspectedSize(inspection.size()) + "    ·    文件修改时间 "
                + ReportView.timestamp(inspection) + "    ·    " + inspection.path().getParent();
        fileDetail.setText(detail);
        fileDetail.setToolTipText(detail);
        report.showResults(inspection, previousInspection);
        previousInspection = inspection;
    }

    private static String inspectedSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }

    private void refreshActions() {
        boolean idle = active == null;
        boolean referenceSupported = lastReport != null && !lastReport.artifacts().isEmpty()
                && lastReport.results().stream().anyMatch(result -> "release".equals(result.id()));
        referenceButton.setVisible(referenceSupported);
        resetReference.setVisible(referenceSupported && options.referenceFile() != null);
        folderButton.setVisible(currentZip != null);
        copyButton.setVisible(lastReport != null);
        recheckButton.setVisible(currentZip != null);
        recheckButton.setEnabled(idle);
        progress.setVisible(!idle);
    }

    private void chooseReference() {
        if (lastReport == null || lastReport.artifacts().isEmpty()) {
            return;
        }
        JComboBox<String> entries = new JComboBox<>(lastReport.artifacts().toArray(String[]::new));
        entries.getAccessibleContext().setAccessibleName("包内发行文件");
        if (!options.artifactEntry().isBlank()) {
            entries.setSelectedItem(options.artifactEntry());
        }
        JPanel content = Appearance.column();
        content.add(Appearance.label("选择要核对的包内文件", 14, true, Appearance.TEXT));
        content.add(Box.createVerticalStrut(6));
        content.add(entries);
        if (JOptionPane.showConfirmDialog(this, content, "核对发行文件",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        JFileChooser chooser = fileChooser("选择本次已验收的发行文件");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            options = new Options((String) entries.getSelectedItem(), chooser.getSelectedFile().toPath());
            recheck();
        }
    }

    private void resetReference() {
        options = Options.defaults();
        recheck();
    }

    private void recheck() {
        if (currentZip != null) {
            inspect(currentZip);
        }
    }

    private void copyReport() {
        if (lastReport == null) {
            return;
        }
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(ReportView.shareText(lastReport)), null);
            showMessage("已复制检查结果。");
        } catch (IllegalStateException error) {
            showMessage("剪贴板正忙，请稍后再试。");
        }
    }

    private void openZipFolder() {
        if (currentZip != null) {
            openDirectory(currentZip.getParent());
        }
    }

    private void showChecks() {
        JPanel details = Appearance.column();
        details.add(Appearance.label("已配置的检查", 15, true, Appearance.TEXT));
        details.add(Box.createVerticalStrut(7));
        if (lastReport == null) {
            details.add(Appearance.label("提交材料检查", 13, true, Appearance.TEXT));
            details.add(Appearance.text("README 和发行物检查随助手发布。打开 ZIP 后查看当前启用项。",
                    13, Appearance.MUTED));
        } else {
            lastReport.results().forEach(result ->
                    details.add(Appearance.label(result.title(), 13, false, Appearance.TEXT)));
        }
        details.add(Box.createVerticalStrut(10));
        details.add(Appearance.text("插件文件夹" + System.lineSeparator() + pluginDirectory,
                12, Appearance.MUTED));
        Object[] actions = {"打开插件文件夹", "关闭"};
        if (JOptionPane.showOptionDialog(this, details, "检查项目", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, actions, actions[1]) == 0) {
            try {
                openDirectory(Files.createDirectories(pluginDirectory));
            } catch (IOException error) {
                showMessage("无法打开插件文件夹。");
            }
        }
    }

    private void openDirectory(Path directory) {
        try {
            Desktop.getDesktop().open(directory.toFile());
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException error) {
            showMessage("无法打开文件夹。可查看界面显示的文件位置。");
        }
    }

    void showMessage(String text) {
        message.setText(text);
        message.setToolTipText(text.isEmpty() ? null : text);
    }

    private final class ZipDrop extends TransferHandler {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean canImport(TransferSupport support) {
            if (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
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
                Object transfer = support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                if (transfer instanceof List<?> files && files.size() == 1
                        && files.get(0) instanceof File file) {
                    inspect(file.toPath());
                } else {
                    showMessage("每次检查一个 ZIP，请只拖入一份文件。");
                }
                return true;
            } catch (IOException | UnsupportedFlavorException error) {
                showMessage("无法读取拖入的文件。请按「选择 ZIP」重新选择。");
                return false;
            }
        }
    }
}
