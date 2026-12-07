package cn.zipchecker.desktop;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import javax.swing.SwingUtilities;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            if (args.length > 0 && "--classic".equals(args[0])) {
                openClassic(args);
                return;
            }
            SubmissionWorkbench window = new SubmissionWorkbench(pluginDirectory());
            if (args.length == 1) {
                try {
                    window.openArchive(Path.of(args[0]));
                } catch (InvalidPathException error) {
                    window.openWithMessage("无法识别这个文件路径。请在窗口中选择 ZIP。");
                }
            } else if (args.length > 1) {
                window.openWithMessage("每次检查一个 ZIP。请在窗口中选择一份文件。");
            } else {
                window.showLauncher();
            }
        });
    }

    private static void openClassic(String[] args) {
        SubmissionWindow window = new SubmissionWindow(pluginDirectory());
        window.setVisible(true);
        if (args.length == 2) {
            try {
                window.inspect(Path.of(args[1]));
            } catch (InvalidPathException error) {
                window.showMessage("无法识别这个文件路径。请在窗口中选择 ZIP。");
            }
        } else if (args.length > 2) {
            window.showMessage("每次检查一个 ZIP。请在窗口中选择一份文件。");
        }
    }

    private static Path pluginDirectory() {
        String override = System.getProperty("zipchecker.plugins");
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath().normalize();
        }
        try {
            Path location = Path.of(Main.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path application = Files.isDirectory(location) ? location : location.getParent();
            return application.resolve("plugins");
        } catch (URISyntaxException | IllegalArgumentException error) {
            return Path.of("plugins").toAbsolutePath().normalize();
        }
    }
}
