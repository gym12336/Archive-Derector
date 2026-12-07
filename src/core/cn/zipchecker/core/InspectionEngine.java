package cn.zipchecker.core;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;
import cn.zipchecker.api.RuleResult.Status;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Stream;

public final class InspectionEngine {
    private InspectionEngine() {
    }

    public static Inspection inspect(Path zip, Path pluginDir, Options options) throws IOException {
        Objects.requireNonNull(options);
        Path path = zip.toAbsolutePath().normalize();
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
        if (!attributes.isRegularFile()) {
            throw new IOException("请选择一个 ZIP 文件。");
        }
        Inspection inspection;
        try (ZipArchive archive = ZipArchive.open(path)) {
            List<String> artifacts = StructureRule.artifacts(archive);
            List<RuleResult> results = new ArrayList<>();
            results.add(StructureRule.check(archive, artifacts));
            runPlugins(results, archive, pluginDir, options);
            inspection = new Inspection(path, attributes.size(), attributes.lastModifiedTime(), results, artifacts);
        }
        BasicFileAttributes current = Files.readAttributes(path, BasicFileAttributes.class);
        if (!current.isRegularFile() || current.size() != attributes.size()
                || !current.lastModifiedTime().equals(attributes.lastModifiedTime())
                || !Objects.equals(current.fileKey(), attributes.fileKey())) {
            throw new IOException("检查期间 ZIP 已发生变化。请对当前文件重新检查。");
        }
        return inspection;
    }

    public static List<RuleResult> runPlugins(ArchiveView archive, Path pluginDir, Options options) {
        List<RuleResult> results = new ArrayList<>();
        runPlugins(results, archive, pluginDir, options);
        return results;
    }

    private static void runPlugins(List<RuleResult> results, ArchiveView archive, Path pluginDir,
                                   Options options) {
        if (pluginDir == null || Files.notExists(pluginDir)) {
            return;
        }

        List<Path> pluginFiles;
        try (Stream<Path> files = Files.list(pluginDir)) {
            pluginFiles = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted()
                    .toList();
        } catch (IOException | RuntimeException failure) {
            results.add(incomplete("plugin-directory", "检查插件", "", failure));
            return;
        }

        Set<String> ids = new HashSet<>();
        ids.add(StructureRule.ID);
        for (Path pluginFile : pluginFiles) {
            runPluginFile(results, ids, archive, pluginFile, options);
        }
    }

    private static void runPluginFile(List<RuleResult> results, Set<String> ids, ArchiveView archive,
                                      Path pluginFile, Options options) {
        String name = pluginFile.getFileName().toString();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{pluginFile.toUri().toURL()},
                CheckRule.class.getClassLoader())) {
            ServiceLoader<CheckRule> services = ServiceLoader.load(CheckRule.class, loader);
            boolean found = false;
            for (ServiceLoader.Provider<CheckRule> provider : services.stream().toList()) {
                if (provider.type().getClassLoader() == loader) {
                    found = true;
                    runRule(results, ids, archive, provider.get(), options, name);
                }
            }
            if (!found) {
                results.add(incomplete("plugin:" + name, name, "",
                        new IOException("JAR 中没有登记可用的检查规则。")));
            }
        } catch (IOException | RuntimeException | ServiceConfigurationError | LinkageError | AssertionError failure) {
            results.add(incomplete("plugin:" + name, name, "", failure));
        }
    }

    private static void runRule(List<RuleResult> results, Set<String> ids, ArchiveView archive,
                                CheckRule rule, Options options, String name) {
        String id = rule.id();
        String title = rule.title();
        if (id == null || id.isBlank() || title == null || title.isBlank()) {
            results.add(incomplete("plugin:" + name, name, "",
                    new IOException("插件缺少检查名称或编号。")));
            return;
        }
        if (!ids.add(id)) {
            results.add(incomplete("plugin:" + name, title, "",
                    new IOException("存在重复的检查编号 " + id + "。")));
            return;
        }
        try {
            RuleResult result = rule.check(archive, options);
            if (result == null || !id.equals(result.id())) {
                throw new IOException("插件返回的检查结果不符合约定。");
            }
            results.add(result);
        } catch (IOException | RuntimeException | LinkageError | AssertionError failure) {
            results.add(incomplete(id, title, name, failure));
        }
    }

    private static RuleResult incomplete(String id, String title, String path, Throwable failure) {
        String message = failure.getMessage();
        String detail = message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
        return new RuleResult(id, title, Status.INCOMPLETE, List.of(new Finding(
                "检查未完成", path, 0, detail, "核对插件及检查所需文件后，再复查当前 ZIP。")));
    }
}
