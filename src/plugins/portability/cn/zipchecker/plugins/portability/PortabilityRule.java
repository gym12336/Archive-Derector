package cn.zipchecker.plugins.portability;

import cn.zipchecker.api.ArchiveView;
import cn.zipchecker.api.CheckRule;
import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Options;
import cn.zipchecker.api.RuleResult;

import java.util.List;

/**
 * 跨平台解压兼容检查。
 *
 * <p>只读取归档中的文件名，不读取文件内容，也不改动归档。具体检查项在后续提交中补齐。
 */
public final class PortabilityRule implements CheckRule {
    @Override
    public String id() {
        return "portability";
    }

    @Override
    public String title() {
        return "跨平台解压兼容";
    }

    @Override
    public RuleResult check(ArchiveView archive, Options options) {
        return new RuleResult(id(), title(), RuleResult.Status.INCOMPLETE, List.of(
            new Finding("跨平台检查尚未实现", "", 0,
                "插件骨架已登记，本机暂不提供跨平台解压兼容检查。",
                "更新到包含规则的插件版本后再检查。")
        ));
    }
}
