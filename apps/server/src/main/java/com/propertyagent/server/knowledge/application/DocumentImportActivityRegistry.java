package com.propertyagent.server.knowledge.application;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 本进程正在发起/提交的导入键集合；补偿任务跳过仍活跃的旧 PUT。 */
@Component
public class DocumentImportActivityRegistry {

    private final Set<String> activeKeys = ConcurrentHashMap.newKeySet();

    public boolean start(String physicalKey) { return activeKeys.add(physicalKey); }
    public void finish(String physicalKey) { activeKeys.remove(physicalKey); }
    public boolean isActive(String physicalKey) { return activeKeys.contains(physicalKey); }
}
