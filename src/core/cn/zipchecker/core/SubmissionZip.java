package cn.zipchecker.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

final class SubmissionZip implements AutoCloseable {
    private static final int BUFFER_SIZE = 64 * 1024;

    private final ZipFile zip;
    private final Map<String, ZipEntry> entries;

    private SubmissionZip(ZipFile zip) throws IOException {
        this.zip = zip;
        Map<String, ZipEntry> index = new LinkedHashMap<>();
        Enumeration<? extends ZipEntry> values = zip.entries();
        while (values.hasMoreElements()) {
            ZipEntry entry = values.nextElement();
            boolean directory = entry.isDirectory() || entry.getName().endsWith("\\");
            String path = normalize(entry.getName(), directory);
            if (index.putIfAbsent(path, entry) != null) {
                throw new IOException("ZIP 中存在重复路径 " + path + "，请重新打包。");
            }
        }
        validateHierarchy(index.keySet());
        entries = Collections.unmodifiableMap(index);
    }

    static SubmissionZip open(Path path) throws IOException {
        ZipFile zip = openZip(path);
        try {
            return new SubmissionZip(zip);
        } catch (IOException | RuntimeException failure) {
            try {
                zip.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private static ZipFile openZip(Path path) throws IOException {
        try {
            return new ZipFile(path.toFile(), StandardCharsets.UTF_8);
        } catch (ZipException utf8Failure) {
            try {
                return new ZipFile(path.toFile(), Charset.forName("GB18030"));
            } catch (ZipException legacyFailure) {
                utf8Failure.addSuppressed(legacyFailure);
                throw new IOException("无法打开 ZIP，请确认文件格式并重新打包。", utf8Failure);
            }
        }
    }

    static String normalize(String name, boolean directory) throws IOException {
        String path = name.replace('\\', '/');
        if (path.startsWith("/") || path.indexOf(':') >= 0
                || path.codePoints().anyMatch(Character::isISOControl)) {
            throw invalidPath(name);
        }
        List<String> components = new ArrayList<>();
        for (String component : path.split("/")) {
            if (component.equals("..")) {
                throw invalidPath(name);
            }
            if (!component.isEmpty() && !component.equals(".")) {
                if (component.isBlank()) {
                    throw invalidPath(name);
                }
                components.add(component);
            }
        }
        if (components.isEmpty()) {
            throw invalidPath(name);
        }
        return String.join("/", components) + (directory ? "/" : "");
    }

    private static IOException invalidPath(String name) {
        return new IOException("发现无法处理的路径「" + name + "」。");
    }

    static void validateHierarchy(Set<String> paths) throws IOException {
        for (String path : paths) {
            for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
                String directory = path.substring(0, slash);
                if (paths.contains(directory)) {
                    throw new IOException("文件和目录使用了相同路径 " + directory + "，请重新整理压缩包。");
                }
            }
        }
    }

    Map<String, ZipEntry> entries() {
        return entries;
    }

    String comment() {
        return zip.getComment();
    }

    InputStream open(ZipEntry entry) throws IOException {
        return zip.getInputStream(entry);
    }

    Map<String, String> verifyContents(boolean hashFiles) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        Map<String, String> hashes = new LinkedHashMap<>();
        for (Map.Entry<String, ZipEntry> indexed : entries.entrySet()) {
            String path = indexed.getKey();
            ZipEntry entry = indexed.getValue();
            CRC32 crc = new CRC32();
            MessageDigest digest = hashFiles && !path.endsWith("/") ? newSha256() : null;
            long size = 0;
            try (InputStream input = open(entry)) {
                for (int count; (count = input.read(buffer)) != -1;) {
                    checkInterrupted();
                    crc.update(buffer, 0, count);
                    if (digest != null) {
                        digest.update(buffer, 0, count);
                    }
                    size += count;
                }
            } catch (IOException failure) {
                throw new IOException("无法完整读取包内条目「" + path + "」，请重新打包。", failure);
            }
            if (entry.getSize() != size || entry.getCrc() != crc.getValue()
                    || (path.endsWith("/") && size != 0)) {
                throw new IOException("包内条目「" + path + "」的内容校验失败，请重新打包。");
            }
            if (digest != null) {
                hashes.put(path, HexFormat.of().formatHex(digest.digest()));
            }
        }
        return hashes;
    }

    static String sha256(Path path) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream input = Files.newInputStream(path)) {
            for (int count; (count = input.read(buffer)) != -1;) {
                checkInterrupted();
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Java 运行环境缺少 SHA-256。", unavailable);
        }
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("检查已取消。");
        }
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}

