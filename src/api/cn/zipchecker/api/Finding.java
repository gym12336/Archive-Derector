package cn.zipchecker.api;

import java.util.Objects;

public record Finding(String message, String path, int line, String detail, String suggestion) {
    public Finding {
        Objects.requireNonNull(message);
        Objects.requireNonNull(path);
        Objects.requireNonNull(detail);
        Objects.requireNonNull(suggestion);
        if (line < 0) {
            throw new IllegalArgumentException("Line number must be zero or positive");
        }
    }
}
