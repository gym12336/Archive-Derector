package cn.zipchecker.api;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Set;

public interface ArchiveView {
    int MAX_TEXT_BYTES = 2 * 1024 * 1024;

    /**
     * Returns case-sensitive file paths separated by slashes, relative to the
     * submission wrapper when present. The view is valid during a rule call.
     */
    Set<String> files();

    default boolean contains(String path) {
        return files().contains(path);
    }

    /**
     * Returns true when the archive's file names were stored in a legacy charset
     * (for example GB18030) instead of UTF-8. Rules can use this to warn about
     * names that other operating systems will extract as mojibake.
     */
    default boolean legacyNameEncoding() {
        return false;
    }

    /**
     * Opens a stream for a file in the archive. The caller closes the stream.
     */
    InputStream open(String path) throws IOException;

    default String readText(String path) throws IOException {
        try (InputStream stream = open(path)) {
            byte[] bytes = stream.readNBytes(MAX_TEXT_BYTES + 1);
            if (bytes.length > MAX_TEXT_BYTES) {
                throw new IOException("文本文件超过 2 MB，无法检查 " + path);
            }

            try {
                String content = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
                return content.startsWith("\uFEFF") ? content.substring(1) : content;
            } catch (CharacterCodingException error) {
                throw new IOException("请将文本文件保存为 UTF-8 编码 " + path, error);
            }
        }
    }
}
