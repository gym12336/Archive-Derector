package cn.zipchecker.api;

import java.util.List;
import java.util.Objects;

public record RuleResult(String id, String title, Status status, List<Finding> findings) {
    public enum Status {
        PASS, WARNING, ISSUE, INCOMPLETE
    }

    public RuleResult {
        if (Objects.requireNonNull(id).isBlank() || Objects.requireNonNull(title).isBlank()) {
            throw new IllegalArgumentException("Check id and title must be present");
        }
        Objects.requireNonNull(status);
        findings = List.copyOf(findings);
    }
}
