package cn.zipchecker.core;

import cn.zipchecker.api.ArchiveView;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

final class ZipArchive implements ArchiveView, AutoCloseable {
    private final ZipFile zip;
    private final Map<String, ZipEntry> index;
    private final String wrapper;
    private final List<String> outsideWrapper;
    private final boolean legacyNameEncoding;

    static ZipArchive open(Path path) throws IOException {
        Opened opened = openZip(path);
        try {
            return new ZipArchive(opened.zip(), opened.legacyNameEncoding());
        } catch (IOException | RuntimeException failure) {
            try {
                opened.zip().close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private static Opened openZip(Path path) throws IOException {
        try {
            return new Opened(new ZipFile(path.toFile(), StandardCharsets.UTF_8), false);
        } catch (ZipException utf8Error) {
            try {
                return new Opened(new ZipFile(path.toFile(), Charset.forName("GB18030")), true);
            } catch (ZipException legacyError) {
                utf8Error.addSuppressed(legacyError);
                throw new IOException("无法打开 ZIP，请确认文件完整并重新打包。", utf8Error);
            }
        }
    }

    private ZipArchive(ZipFile zip, boolean legacyNameEncoding) throws IOException {
        this.zip = zip;
        this.legacyNameEncoding = legacyNameEncoding;
        Map<String, ZipEntry> entries = indexFiles(zip);
        wrapper = findWrapper(entries.keySet());
        if (wrapper.isEmpty()) {
            index = Collections.unmodifiableMap(entries);
            outsideWrapper = List.of();
        } else {
            String prefix = wrapper + "/";
            Map<String, ZipEntry> wrappedFiles = new LinkedHashMap<>();
            List<String> outside = new ArrayList<>();
            for (Map.Entry<String, ZipEntry> entry : entries.entrySet()) {
                if (entry.getKey().startsWith(prefix)) {
                    wrappedFiles.put(entry.getKey().substring(prefix.length()), entry.getValue());
                } else {
                    outside.add(entry.getKey());
                }
            }
            index = Collections.unmodifiableMap(wrappedFiles);
            outsideWrapper = List.copyOf(outside);
        }
    }

    private static Map<String, ZipEntry> indexFiles(ZipFile zip) throws IOException {
        Map<String, ZipEntry> files = new LinkedHashMap<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || entry.getName().endsWith("\\")) {
                continue;
            }
            String path = normalizedPath(entry.getName());
            if (files.putIfAbsent(path, entry) != null) {
                throw new IOException("ZIP 中存在重复的文件路径 " + path + "。请重新打包。");
            }
        }
        return files;
    }

    private static String normalizedPath(String name) throws IOException {
        String path = name.replace('\\', '/');
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*") || path.indexOf('\0') >= 0) {
            throw invalidPath(name);
        }
        List<String> components = new ArrayList<>();
        for (String component : path.split("/")) {
            if ("..".equals(component)) {
                throw invalidPath(name);
            }
            if (!component.isEmpty() && !".".equals(component)) {
                components.add(component);
            }
        }
        if (components.isEmpty()) {
            throw invalidPath(name);
        }
        return String.join("/", components);
    }

    private static IOException invalidPath(String path) {
        return new IOException("ZIP 中包含无法检查的文件路径 " + path + "。请重新打包。");
    }

    private static String findWrapper(Set<String> files) {
        Set<String> candidates = new LinkedHashSet<>();
        for (String file : files) {
            int slash = file.indexOf('/');
            if (slash < 0) {
                continue;
            }
            String top = file.substring(0, slash);
            if (top.equals("project") || top.equals("release")) {
                return "";
            }
            String child = file.substring(slash + 1);
            if (child.startsWith("project/") || child.startsWith("release/")) {
                candidates.add(top);
            }
        }
        if (candidates.size() == 1) {
            return candidates.iterator().next();
        }
        return "";
    }

    String wrapper() {
        return wrapper;
    }

    List<String> outsideWrapper() {
        return outsideWrapper;
    }

    @Override
    public Set<String> files() {
        return index.keySet();
    }

    @Override
    public boolean legacyNameEncoding() {
        return legacyNameEncoding;
    }

    @Override
    public InputStream open(String path) throws IOException {
        ZipEntry entry = index.get(path);
        if (entry == null) {
            throw new FileNotFoundException("ZIP 中没有文件 " + path);
        }
        return zip.getInputStream(entry);
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    private record Opened(ZipFile zip, boolean legacyNameEncoding) { }
}
