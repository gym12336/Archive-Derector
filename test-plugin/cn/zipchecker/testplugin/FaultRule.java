package cn.zipchecker.testplugin;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.io.IOException;

public final class FaultRule implements CheckRule {
    @Override
    public String id() {
        return "fault";
    }

    @Override
    public String title() {
        return "测试插件异常";
    }

    @Override
    public RuleResult check(ArchiveView archive, Options options) throws IOException {
        throw new IOException("模拟插件执行错误");
    }
}
