package cn.zipchecker.api;

import java.nio.file.Path;
import java.util.Objects;

public record Options(String artifactEntry, Path referenceFile) {
    public Options {
        Objects.requireNonNull(artifactEntry);
    }

    public static Options defaults() {
        return new Options("", null);
    }
}
