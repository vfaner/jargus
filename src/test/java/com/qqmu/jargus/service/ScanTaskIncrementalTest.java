package com.qqmu.jargus.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 增量扫描的快照筛选规则：只拷变更文件 + 构建/环境描述文件。 */
class ScanTaskIncrementalTest {

    private static final Set<String> CHANGED = Set.of(
            "src/main/java/com/example/OrderService.java",
            "src/main/resources/mapper/OrderMapper.xml");

    @Test
    void changedFilesAreCopied() {
        assertTrue(ScanTaskService.shouldIncludeForIncremental(
                "src/main/java/com/example/OrderService.java", CHANGED));
        assertTrue(ScanTaskService.shouldIncludeForIncremental(
                "src\\main\\resources\\mapper\\OrderMapper.xml", CHANGED));
    }

    @Test
    void untouchedFilesAreSkipped() {
        assertFalse(ScanTaskService.shouldIncludeForIncremental(
                "src/main/java/com/example/UserService.java", CHANGED));
    }

    @Test
    void buildDescriptorsAreAlwaysCopied() {
        for (String f : new String[]{"pom.xml", "build.gradle", "settings.gradle",
                "gradle.properties", ".mvn/wrapper/maven-wrapper.properties", "mvnw", "gradlew"}) {
            assertTrue(ScanTaskService.shouldIncludeForIncremental(f, CHANGED), f);
        }
    }

    @Test
    void nullIncludeMeansFullCopy() {
        assertTrue(ScanTaskService.shouldIncludeForIncremental("any/File.java", null));
    }
}
