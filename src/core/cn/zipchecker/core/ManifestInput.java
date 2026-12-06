package cn.zipchecker.core;

import java.nio.file.Path;
import java.util.Objects;

/** The single material checklist selected for a submission. */
public record ManifestInput(Kind kind, Path file, String text, String entry) {
    public enum Kind { EMBEDDED, FILE, TEXT }

    public ManifestInput {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(text);
        Objects.requireNonNull(entry);
        if (kind == Kind.FILE) {
            Objects.requireNonNull(file);
        }
    }

    public static ManifestInput embedded(String entry) {
        return new ManifestInput(Kind.EMBEDDED, null, "", entry);
    }

    public static ManifestInput file(Path file) {
        return new ManifestInput(Kind.FILE, file.toAbsolutePath().normalize(), "", "");
    }

    public static ManifestInput text(String text) {
        return new ManifestInput(Kind.TEXT, null, text, "");
    }
}
