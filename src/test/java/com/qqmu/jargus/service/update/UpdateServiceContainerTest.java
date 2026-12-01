package com.qqmu.jargus.service.update;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 容器内禁用一键更新的判定逻辑：容器里 PID 1 退出会终止重启脚本，
 * 更新只会把服务停掉，必须在下载任何文件前拦截。
 */
class UpdateServiceContainerTest {

    @Test
    void dockerMarkerMeansContainer() {
        assertTrue(UpdateService.isContainerEnv(true, false, null, null));
    }

    @Test
    void podmanMarkerMeansContainer() {
        assertTrue(UpdateService.isContainerEnv(false, true, null, null));
    }

    @Test
    void kubernetesServiceHostMeansContainer() {
        assertTrue(UpdateService.isContainerEnv(false, false, null, "10.96.0.1"));
        assertFalse(UpdateService.isContainerEnv(false, false, null, " "));
    }

    @Test
    void cgroupV1MarkersMeanContainer() {
        assertTrue(UpdateService.isContainerEnv(false, false,
                "12:memory:/docker/3f8a9c\n11:cpu:/docker/3f8a9c", null));
        assertTrue(UpdateService.isContainerEnv(false, false,
                "0::/kubepods/burstable/pod123", null));
        assertTrue(UpdateService.isContainerEnv(false, false, "0::/system.slice/containerd.service", null));
        assertTrue(UpdateService.isContainerEnv(false, false, "0::/libpod-abc", null));
    }

    @Test
    void bareMetalOrUnknownIsNotContainer() {
        assertFalse(UpdateService.isContainerEnv(false, false, null, null));
        assertFalse(UpdateService.isContainerEnv(false, false, "0::/system.slice/sshd.service", null));
        assertFalse(UpdateService.isContainerEnv(false, false, "0::/user.slice/user-501.slice", ""));
    }

    /** 当前开发/CI 环境不是容器；若以后在容器里跑测试，这条会提醒改判定逻辑。 */
    @Test
    void localEnvironmentIsNotContainer() {
        assertFalse(UpdateService.isRunningInContainer());
    }
}
