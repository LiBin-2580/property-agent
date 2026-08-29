package com.propertyagent.server.agentbridge.application;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具注册表（Agent Spec §11 工具表为唯一来源）。
 *
 * <p>M4 只注册 4 个工具：query-context/knowledge-search/reply-message/create-work-item；
 * M5/M7 按 Agent Spec §11 增量注册（配置驱动，扩展不改管线代码）。</p>
 */
@Component
public class ToolWhitelist {

    /**
     * 工具规格（名称、风险等级、是否写工具）。
     */
    public record ToolSpec(
            String name,
            String riskLevel,  // L1/L2/L3
            boolean writable   // true=写工具（需要幂等键），false=只读工具
    ) {
    }

    private final Map<String, ToolSpec> registry = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        // M4 注册 4 个工具（Agent Spec §11）
        register(new ToolSpec("query-context", "L1", false));
        register(new ToolSpec("knowledge-search", "L1", false));
        register(new ToolSpec("reply-message", "L1", true));
        register(new ToolSpec("create-work-item", "L3", true));

        // M5 注册维修 Agent 工具（Agent Spec §11 AGENT-002）
        register(new ToolSpec("query-work-order-context", "L1", false));
        register(new ToolSpec("classify-work-order", "L1", true));
        register(new ToolSpec("auto-assign-work-order", "L1", true));
        register(new ToolSpec("request-approval", "L2", true));
    }

    /**
     * 注册工具。
     */
    public void register(ToolSpec spec) {
        registry.put(spec.name(), spec);
    }

    /**
     * 获取工具规格。
     */
    public Optional<ToolSpec> get(String toolName) {
        return Optional.ofNullable(registry.get(toolName));
    }

    /**
     * 检查工具是否已注册。
     */
    public boolean isRegistered(String toolName) {
        return registry.containsKey(toolName);
    }

    /**
     * 获取所有已注册工具名称。
     */
    public Set<String> getAllToolNames() {
        return registry.keySet();
    }
}
