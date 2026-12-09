package com.qqmu.jargus.util;

/**
 * 测试文件判定（统一入口）。
 *
 * <p>此前 {@code CheckContext}、{@code SystemOutChecker}、{@code CodeParseService}
 * 各有一份实现且规则不一致：后两者认 {@code *TestCase.java} / {@code *IT.java}，
 * 前者只认 {@code *Test.java} / {@code *Tests.java}，导致「不扫描测试代码」时
 * 部分集成测试仍被扫描。这里取并集，三处统一调用。
 */
public final class TestFileDetector {

    private TestFileDetector() {
    }

    public static boolean isTestPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        if (normalized.contains("/src/test/") || normalized.startsWith("src/test/")
                || normalized.contains("/test/") || normalized.startsWith("test/")) {
            return true;
        }
        int slash = normalized.lastIndexOf('/');
        String fileName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        return fileName.endsWith("Test.java") || fileName.endsWith("Tests.java")
                || fileName.endsWith("TestCase.java") || fileName.endsWith("IT.java");
    }
}
