package com.propertyagent.server;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Spring Modulith 结构验证（System Design §5.2，ADR-008）。
 *
 * <p>验证模块无环依赖、无未声明依赖；骨架阶段无业务代码，
 * 主要锁定模块注册集合与边界不漂移。</p>
 */
class ModulithStructureTest {

    @Test
    void verifyModuleStructure() {
        ApplicationModules modules = ApplicationModules.of(PropertyAgentServerApplication.class);
        modules.forEach(System.out::println);
        modules.verify();
    }
}
