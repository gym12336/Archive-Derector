package cn.zipchecker.api;

import java.io.IOException;

public interface CheckRule {
    String id();

    String title();

    RuleResult check(ArchiveView archive, Options options) throws IOException;
}
