package com.qqmu.jargus;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Spring 容器装配冒烟测试：纯 JUnit 测试不会实例化 Bean，
 * 构造器选择/循环依赖这类问题只会在真实启动时暴露（v2.0.7 补丁包曾因此启动失败）。
 * 这里用内存 H2 完整启动一次上下文，保证后续改动不会再把应用做成起不来。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "datasource.default.url=jdbc:h2:mem:jargus-ctx-test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "datasource.default.driver-class-name=org.h2.Driver",
        "datasource.default.username=sa",
        "datasource.default.password=",
        "app.work-dir=target/ctx-test-work",
        "app.driver-dir=target/ctx-test-lib",
        "app.update.enabled=false",
        "app.update-check.enabled=false"
})
class ApplicationContextSmokeTest {

    @Test
    void contextLoads() {
        // 能启动即通过；AppStartupListener 会顺带验证建表/迁移/默认账号
    }
}
