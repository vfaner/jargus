package com.qqmu.jargus.service;

import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Windows 网络盘/junction 等文件系统不支持 ATOMIC_MOVE 时的降级路径：
 * 不检出克隆 + 手工写工作区，必须和普通 checkout 得到相同的文件树。
 */
class CiScanExecutorFallbackTest {

    @Test
    void detectsAtomicMoveFailureInCauseChain() {
        Exception wrapped = new RuntimeException(
                new java.nio.file.AtomicMoveNotSupportedException("a", "b", "different disk drive"));
        assertTrue(CiScanExecutor.isAtomicMoveFailure(wrapped));
        assertTrue(CiScanExecutor.isAtomicMoveFailure(
                new RuntimeException("系统无法将文件移到不同的磁盘驱动器")));
        assertFalse(CiScanExecutor.isAtomicMoveFailure(new RuntimeException("boom")));
    }

    @Test
    void materializesWorkingTreeWithoutJgitCheckout(@TempDir Path tmp) throws Exception {
        Path origin = tmp.resolve("origin");
        try (Git git = Git.init().setDirectory(origin.toFile()).call()) {
            Files.writeString(origin.resolve("A.java"), "class A {}");
            Files.createDirectories(origin.resolve("sub"));
            Files.writeString(origin.resolve("sub").resolve("B.java"), "class B {}");
            git.add().addFilepattern(".").call();
            git.commit()
                    .setMessage("init")
                    .setAuthor("tester", "tester@example.com")
                    .setCommitter("tester", "tester@example.com")
                    .call();
        }

        Path cloneDir = tmp.resolve("clone");
        try (Git clone = Git.cloneRepository()
                .setURI(origin.toUri().toString())
                .setDirectory(cloneDir.toFile())
                .setNoCheckout(true)
                .call()) {
            CiScanExecutor executor = new CiScanExecutor(null, null, null);
            executor.materializeWorkingTree(clone, cloneDir, null);
        }

        assertEquals("class A {}", Files.readString(cloneDir.resolve("A.java")));
        assertEquals("class B {}", Files.readString(cloneDir.resolve("sub").resolve("B.java")));
        assertTrue(Files.exists(cloneDir.resolve(".git").resolve("index")));
    }
}
