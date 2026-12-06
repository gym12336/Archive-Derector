package cn.zipchecker.core;

import cn.zipchecker.api.RuleResult;

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

public record Inspection(Path path, long size, FileTime modified, List<RuleResult> results,
                         List<String> artifacts) {
    public Inspection {
        results = List.copyOf(results);
        artifacts = List.copyOf(artifacts);
    }
}
