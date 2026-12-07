package cn.zipchecker.core;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A report and its proposed changes, tied to the inspected ZIP contents. */
public record SubmissionReport(Path archive, String archiveSha256, String manifestSource,
                               List<Check> checks, List<Issue> issues) {
    public SubmissionReport {
        archive = archive.toAbsolutePath().normalize();
        Objects.requireNonNull(archiveSha256);
        Objects.requireNonNull(manifestSource);
        checks = List.copyOf(checks);
        issues = List.copyOf(issues);
    }

    public enum Status { PASS, ISSUE, WARNING, INCOMPLETE }

    public record Check(String title, Status status, String detail) { }

    public record Issue(String title, String path, String detail, Repair repair, String supplementPath,
                        String expectedSha256, String source) {
        public Issue {
            Objects.requireNonNull(title);
            Objects.requireNonNull(path);
            Objects.requireNonNull(detail);
            Objects.requireNonNull(supplementPath);
            Objects.requireNonNull(expectedSha256);
            Objects.requireNonNull(source);
        }

        /** 材料核对产生的问题：修复需要逐项确认。 */
        public Issue(String title, String path, String detail, Repair repair, String supplementPath,
                     String expectedSha256) {
            this(title, path, detail, repair, supplementPath, expectedSha256, "");
        }

        /** 插件检查给出、可以一键应用的修改。 */
        public boolean autoFixable() {
            return repair != null && !source.isEmpty();
        }
    }

    /** Full paths in the ZIP, including the submission's root directory when present. */
    public record Repair(Map<String, String> moves, Set<String> removals) {
        public Repair {
            moves = Map.copyOf(moves);
            removals = Set.copyOf(removals);
        }
    }
}
