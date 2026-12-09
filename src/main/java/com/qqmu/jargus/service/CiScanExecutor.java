package com.qqmu.jargus.service;

import com.qqmu.jargus.entity.CiTriggerConfig;
import com.qqmu.jargus.util.FileUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheBuilder;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * CI 异步扫描执行器
 *
 * 独立成 Bean 是为了让 @Async 通过 Spring 代理生效（同类内部自调用不会走代理），
 * 并统一受 scanTaskExecutor 有界线程池约束，多项目并发扫描时排队执行、互不影响。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CiScanExecutor {

    private final CiTriggerService ciTriggerService;
    private final ScanTaskService scanTaskService;
    private final CiCallbackService ciCallbackService;

    /** 与扫描快照/报告共用同一工作目录；CI 克隆目录必须跟随它，否则 --app.work-dir 对 CI 扫描无效。 */
    @org.springframework.beans.factory.annotation.Value("${app.work-dir:./work}")
    private String workDirConfig;

    /**
     * 克隆仓库并触发扫描（在 scanTaskExecutor 线程池中执行）
     */
    @Async("scanTaskExecutor")
    public void runGitScan(Long recordId, CiTriggerConfig config, String repoUrl,
                           String branch, String commitId, String mrPrId) {
        Path sourceDir = null;
        try {
            ciTriggerService.updateRecordStatus(recordId, "RUNNING", null);

            // 克隆代码
            sourceDir = cloneRepo(config, repoUrl, branch, commitId, recordId);
            if (sourceDir == null) {
                ciTriggerService.updateRecordStatus(recordId, "FAILED", null);
                // 尚未生成扫描任务，按记录级失败回调（commit status = error）
                ciCallbackService.onRecordFailed(recordId);
                return;
            }

            // 增量模式：向平台 API 拉取本次 MR/PR 的变更文件，只把这些文件拷进快照
            java.util.Set<String> changedFiles = null;
            if ("INCREMENTAL".equalsIgnoreCase(config.getScanMode())) {
                String repoToken = CiTriggerService.decryptStored(config.getRepoToken());
                String ownerRepo = CiCallbackService.extractOwnerRepo(repoUrl);
                String platform = config.getPlatform() == null ? "" : config.getPlatform().toUpperCase();
                changedFiles = ciCallbackService.fetchChangedFiles(
                        config, platform, ownerRepo, mrPrId, repoToken);
                if (changedFiles == null) {
                    log.warn("增量模式无法获取变更文件列表，回退全量扫描: recordId={}", recordId);
                } else {
                    log.info("增量扫描: recordId={}, 变更文件 {} 个", recordId, changedFiles.size());
                }
            }

            // 克隆目录本身就是现成源码树，直接拷进任务快照，跳过 zip 往返（省数百 MB 堆峰值）
            var task = scanTaskService.createFromLocalDirectory(
                    sourceDir,
                    "CI-" + recordId,
                    null,
                    Boolean.TRUE.equals(config.getIncludeTestCode()),
                    Boolean.TRUE.equals(config.getEnableAiReview()),
                    Boolean.TRUE.equals(config.getSkipUnitTest()),
                    Boolean.TRUE.equals(config.getNotifyEnabled()),
                    config.getNotifyRecipientIds(),
                    changedFiles
            );

            ciTriggerService.attachTask(recordId, task.getId());
            ciTriggerService.updateRecordStatus(recordId, null, "/scan/result/" + task.getId());
            try {
                scanTaskService.executeScanAsync(task.getId());
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // 排队已满：把扫描任务置失败并释放快照，否则会留下永远 PENDING 的孤儿
                scanTaskService.updateTaskStatus(task.getId(), "FAILED", "扫描排队已满，请稍后重试");
                scanTaskService.discardSnapshot(task.getId());
                throw e;
            }

        } catch (Exception e) {
            log.error("CI 扫描触发失败: recordId={}", recordId, e);
            ciTriggerService.updateRecordStatus(recordId, "FAILED", null);
            ciCallbackService.onRecordFailed(recordId);
        } finally {
            // 扫描基于 createFromZip 落盘的快照进行，克隆目录用完即删，避免磁盘泄漏
            if (sourceDir != null) {
                com.qqmu.jargus.util.FileUtils.deleteRecursively(sourceDir);
            }
        }
    }

    /** 从 http(s)/git/ssh/git@ 地址里取 host；解析失败返回 null，交给 JGit 报明确错误。 */
    private static String repositoryHost(String repoUrl) {
        try {
            String url = repoUrl;
            if (url.startsWith("git@")) {
                url = "ssh://" + url.replaceFirst("^git@([^:]+):", "$1/");
            }
            return java.net.URI.create(url).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 克隆 Git 仓库到按记录隔离的临时目录 {app.work-dir}/ci/{recordId}
     */
    private Path cloneRepo(CiTriggerConfig config, String repoUrl, String branch,
                           String commitId, Long recordId) {
        try {
            // SSRF 防护：只允许常规 git 协议。GENERIC webhook 的 repoUrl 由 payload 提供，
            // 持 token 者也不应能让服务器克隆本地仓库（file:// 或裸路径，JGit 均支持）。
            // 内网 http(s) 自建 GitLab/Gitee 是合法场景，不按 IP 段拦截。
            if (repoUrl == null || !repoUrl.matches("(?i)^(https?|git|ssh)://\\S+|^git@\\S+")) {
                throw new IllegalArgumentException("非法的仓库地址（仅支持 http(s)/git/ssh）: " + repoUrl);
            }
            // 内网 Git 服务器是合法场景，因此不按私网段拦截；但云元数据/链路本地地址
            // 一律不是代码仓库，GENERIC webhook 的 repoUrl 可被持 token 者伪造，必须挡住
            String repoHost = repositoryHost(repoUrl);
            if (repoHost != null && (repoHost.matches("^169\\.254\\.\\d+\\.\\d+$")
                    || repoHost.equalsIgnoreCase("metadata.google.internal")
                    || repoHost.equalsIgnoreCase("metadata")
                    || repoHost.toLowerCase(java.util.Locale.ROOT).startsWith("fe80:"))) {
                throw new IllegalArgumentException("禁止克隆链路本地/云元数据地址: " + repoUrl);
            }
            Path workDir = Paths.get(workDirConfig, "ci", String.valueOf(recordId));
            Files.createDirectories(workDir);

            // 私有库凭据（AES 加密存储，使用时解密）
            String token = CiTriggerService.decryptStored(config.getRepoToken());
            String username = config.getRepoUsername() != null && !config.getRepoUsername().isBlank()
                    ? config.getRepoUsername().trim() : "oauth2";

            try {
                cloneAndCheckout(repoUrl, workDir, branch, username, token, commitId);
                return workDir;
            } catch (Exception first) {
                if (!isAtomicMoveFailure(first)) {
                    throw new IOException("克隆仓库失败: " + first.getMessage(), first);
                }
                // Windows 网络盘 / junction / OneDrive 等文件系统不支持 ATOMIC_MOVE，
                // JGit 的 clone 或 checkout 都会在这里失败。自动降级为
                // 「不检出克隆 + 手工写工作区」，用户不需要换盘或改配置。
                log.warn("检出遇到不支持原子重命名的文件系统，自动切换兼容模式重试: url={}", repoUrl);
                FileUtils.deleteRecursively(workDir);
                Files.createDirectories(workDir);
                try (Git git = buildCloneCommand(repoUrl, workDir, branch, username, token, true).call()) {
                    materializeWorkingTree(git, workDir, commitId);
                }
                return workDir;
            }
        } catch (GitAPIException | IOException e) {
            log.error("克隆仓库失败: url={}, err={}", repoUrl, e.getMessage());
            return null;
        }
    }

    /** 正常路径：克隆并（可选）检出指定 commit；失败时由调用方判断是否走兼容模式。 */
    private void cloneAndCheckout(String repoUrl, Path workDir, String branch,
                                  String username, String token, String commitId)
            throws GitAPIException, IOException {
        try (Git git = buildCloneCommand(repoUrl, workDir, branch, username, token, false).call()) {
            if (commitId != null && !commitId.isEmpty()) {
                git.checkout().setName(commitId).call();
            }
        }
    }

    private CloneCommand buildCloneCommand(String repoUrl, Path workDir, String branch,
                                           String username, String token, boolean noCheckout) {
        CloneCommand cmd = Git.cloneRepository()
                .setURI(repoUrl)
                .setDirectory(workDir.toFile())
                .setBranch(branch != null ? branch : "main")
                .setDepth(1);
        if (noCheckout) {
            cmd.setNoCheckout(true);
        }
        if (token != null && !token.isEmpty()) {
            cmd.setCredentialsProvider(new UsernamePasswordCredentialsProvider(username, token));
        }
        return cmd;
    }

    /**
     * 判断克隆失败是否由「文件系统不支持原子重命名」导致。
     * Windows 网络盘/junction/同步盘上 JGit 检出会抛 AtomicMoveNotSupportedException
     * （文案：无法将文件移到不同的磁盘驱动器），这类环境可以降级处理。
     */
    static boolean isAtomicMoveFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof java.nio.file.AtomicMoveNotSupportedException) {
                return true;
            }
            String message = t.getMessage();
            if (message != null && (message.contains("different disk drive")
                    || message.contains("不同的磁盘驱动器")
                    || message.contains("AtomicMoveNotSupported")
                    // JGit 在部分版本会先包一层 “Could not rename file”，原因链里再挂原子移动异常；
                    // 这里作为兜底触发兼容模式，写文件不依赖重命名，重试无害
                    || message.contains("Could not rename file"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 兼容模式检出：不依赖 JGit 的原子重命名，按目标提交的树逐个写出文件并重建索引。
     * 语义上等价于一次 checkout，但不执行 smudge/filter（扫描只需要文件内容）。
     */
    void materializeWorkingTree(Git git, Path workDir, String commitId) throws IOException {
        Repository repo = git.getRepository();
        ObjectId target;
        try {
            target = (commitId != null && !commitId.isBlank())
                    ? repo.resolve(commitId) : repo.resolve(Constants.HEAD);
        } catch (Exception e) {
            throw new IOException("解析目标提交失败: " + commitId, e);
        }
        if (target == null) {
            if (commitId == null || commitId.isBlank()) {
                // 空仓库（零提交）没有 HEAD；普通 clone 也会得到空工作区，这里保持一致
                log.info("空仓库（无提交），兼容模式按空工作区处理");
                return;
            }
            throw new IOException("克隆结果中找不到提交: " + commitId);
        }

        Path root = workDir.toAbsolutePath().normalize();
        DirCache index = repo.lockDirCache();
        boolean committed = false;
        try (ObjectReader reader = repo.newObjectReader();
             RevWalk revWalk = new RevWalk(repo)) {
            RevTree tree = revWalk.parseTree(target);
            DirCacheBuilder builder = index.builder();
            try (TreeWalk walk = new TreeWalk(repo)) {
                walk.addTree(tree);
                walk.setRecursive(true);
                while (walk.next()) {
                    String path = walk.getPathString();
                    FileMode mode = walk.getFileMode(0);
                    ObjectId blobId = walk.getObjectId(0);
                    Path targetFile = root.resolve(path).normalize();
                    if (!targetFile.startsWith(root)) {
                        continue;
                    }
                    // 子模块（gitlink）不递归检出，建空目录占位
                    if (mode.getObjectType() == Constants.OBJ_COMMIT) {
                        Files.createDirectories(targetFile);
                        continue;
                    }
                    Files.createDirectories(targetFile.getParent());
                    if (mode == FileMode.SYMLINK) {
                        byte[] link = reader.open(blobId, Constants.OBJ_BLOB).getBytes();
                        try {
                            Files.deleteIfExists(targetFile);
                            Files.createSymbolicLink(targetFile,
                                    Paths.get(new String(link, StandardCharsets.UTF_8)));
                        } catch (Exception e) {
                            // Windows 默认无符号链接权限：退化为普通文件，扫描仍可读
                            Files.write(targetFile, link);
                        }
                    } else {
                        try (var in = reader.open(blobId, Constants.OBJ_BLOB).openStream();
                             OutputStream out = Files.newOutputStream(targetFile)) {
                            in.transferTo(out);
                        }
                    }
                    DirCacheEntry entry = new DirCacheEntry(path);
                    entry.setFileMode(mode);
                    entry.setObjectId(blobId);
                    entry.setLength(reader.getObjectSize(blobId, Constants.OBJ_BLOB));
                    builder.add(entry);
                }
            }
            builder.finish();
            builder.commit();
            committed = true;
        } finally {
            if (!committed) {
                index.unlock();
            }
        }
    }
}
