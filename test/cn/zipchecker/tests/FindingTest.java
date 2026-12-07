package cn.zipchecker.tests;

import cn.zipchecker.api.Finding;
import cn.zipchecker.api.Finding.Fix;

public final class FindingTest {
    public static void main(String[] args) {
        Finding textOnly = new Finding("提示", "project/README.md", 3, "详情", "建议");
        require(textOnly.fix() == null, "the five-argument constructor must keep working without a fix");

        Finding rename = new Finding("改名", "project/README.md", 0, "详情", "建议",
                new Fix(Fix.Kind.RENAME, "project/readme.md"));
        require(rename.fix() != null && rename.fix().kind() == Fix.Kind.RENAME,
                "a rename fix must be kept");
        require(rename.fix().targetPath().equals("project/readme.md"), "the target path must be kept");

        Finding remove = new Finding("移除", "project/__MACOSX/._x", 0, "详情", "建议",
                new Fix(Fix.Kind.REMOVE, ""));
        require(remove.fix().kind() == Fix.Kind.REMOVE && remove.fix().targetPath().isEmpty(),
                "a remove fix needs no target");

        boolean rejected = false;
        try {
            new Fix(Fix.Kind.RENAME, "  ");
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        require(rejected, "a rename without a target path must be rejected");

        System.out.println("Finding fix assertions passed");
    }

    private static void require(boolean condition, String explanation) {
        if (!condition) {
            throw new AssertionError(explanation);
        }
    }
}
