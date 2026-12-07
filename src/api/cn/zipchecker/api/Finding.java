package cn.zipchecker.api;

import java.util.Objects;

/**
 * 一条检查结论。文字字段用于展示，{@link #fix()} 为可选的机器可读修改建议；
 * 没有把握自动处理时保持为 {@code null}。
 */
public record Finding(String message, String path, int line, String detail, String suggestion,
                      Fix fix) {
    public Finding {
        Objects.requireNonNull(message);
        Objects.requireNonNull(path);
        Objects.requireNonNull(detail);
        Objects.requireNonNull(suggestion);
        if (line < 0) {
            throw new IllegalArgumentException("Line number must be zero or positive");
        }
    }

    /** 兼容只给文字结论的调用方：不提供自动修改。 */
    public Finding(String message, String path, int line, String detail, String suggestion) {
        this(message, path, line, detail, suggestion, null);
    }

    /**
     * 机器可读的修改建议。{@link Kind#RENAME} 需要目标路径，
     * {@link Kind#REMOVE} 表示移除该条目、目标路径为空。
     */
    public record Fix(Kind kind, String targetPath) {
        public enum Kind {
            RENAME, REMOVE
        }

        public Fix {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(targetPath);
            if (kind == Kind.RENAME && targetPath.isBlank()) {
                throw new IllegalArgumentException("RENAME needs a target path");
            }
        }
    }
}
