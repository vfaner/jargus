package com.qqmu.jargus.service.update;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 远端版本号会拼进下载文件名与重启脚本，必须先过白名单。 */
class UpdateServiceVersionTest {

    @Test
    void acceptsNormalVersions() {
        assertTrue(UpdateService.isSafeVersion("2.0.8"));
        assertTrue(UpdateService.isSafeVersion("2.0.8-rc1"));
        assertTrue(UpdateService.isSafeVersion("2.0.8+build_1"));
    }

    @Test
    void rejectsShellMetacharactersAndOversizedValues() {
        assertFalse(UpdateService.isSafeVersion("2.0.8\";rm -rf /;\""));
        assertFalse(UpdateService.isSafeVersion("2.0.8 && id"));
        assertFalse(UpdateService.isSafeVersion("2.0.8/../../etc/passwd"));
        assertFalse(UpdateService.isSafeVersion(null));
        assertFalse(UpdateService.isSafeVersion(""));
        assertFalse(UpdateService.isSafeVersion("1".repeat(65)));
    }
}
