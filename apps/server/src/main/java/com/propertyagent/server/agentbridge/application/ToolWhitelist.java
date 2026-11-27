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
 * <p>M4 注册 query-context/reply-message/create-work-item；P018 以
 * wiki-index/wiki-read-pages（仅 CUSTOMER_SERVICE）替代已下线的 knowledge-search；
 * M5/M7 按 Agent Spec §11 增量注册（配置驱动，扩展不改管线代码）。</p>
 */
@Component
public class ToolWhitelist {

    /**
     * 工具规格（名称、风险等级、是否写工具、允许的 Agent 类型）。
     *
     * <p>{@code allowedAgentTypes} 为空集表示所有 Agent 类型均可调用（M4 工具默认行为）；
     * 非空集表示仅集合中的 Agent 类型可调用（M5 工具仅允许 WORK_ORDER）。</p>
     */
    public record ToolSpec(
            String name,
            String riskLevel,                      // L1/L2/L3
            boolean writable,                      // true=写工具（需要幂等键），false=只读工具
            Set<String> allowedAgentTypes           // 允许的 Agent 类型（空集=全部允许）
    ) {
    }

    private final Map<String, ToolSpec> registry = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        // M4 注册 3 个工具（Agent Spec §11，允许所有 Agent 类型）
        register(new ToolSpec("query-context", "L1", false, Set.of()));
        register(new ToolSpec("reply-message", "L1", true, Set.of()));
        register(new ToolSpec("create-work-item", "L3", true,
                Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION")));

        // P018 LLM Wiki 导航（ADR-024）：Phase 1 客服，Phase 3 扩展维修/追缴（按 agentType 推导受众与预算），
        // 旧 knowledge-search 已下线以关闭跨受众旁路。
        register(new ToolSpec("wiki-index", "L1", false,
                Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION")));
        register(new ToolSpec("wiki-read-pages", "L1", false,
                Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION")));

        // M5 注册维修 Agent 工具（Agent Spec §11 AGENT-002，仅 WORK_ORDER 类型）
        register(new ToolSpec("query-work-order-context", "L1", false, Set.of("WORK_ORDER")));
        register(new ToolSpec("classify-work-order", "L1", true, Set.of("WORK_ORDER")));
        register(new ToolSpec("auto-assign-work-order", "L1", true, Set.of("WORK_ORDER")));
        register(new ToolSpec("request-approval", "L2", true, Set.of("WORK_ORDER", "COLLECTION")));

        // M5 注册客服 Agent 工具（Agent Spec §11 AGENT-001，仅 CUSTOMER_SERVICE 类型）
        register(new ToolSpec("create-work-order", "L1", true, Set.of("CUSTOMER_SERVICE")));
        register(new ToolSpec("handoff-collection", "L1", true, Set.of("CUSTOMER_SERVICE")));

        // M7 注册财务追缴 Agent 工具（仅 COLLECTION 类型）
        register(new ToolSpec("record-payment-promise", "L1", true, Set.of("COLLECTION")));
        register(new ToolSpec("pause-collection-dispute", "L1", true, Set.of("COLLECTION")));
        register(new ToolSpec("suggest-collection-recovery", "L1", true, Set.of("COLLECTION")));
        register(new ToolSpec("send-reminder", "L1", true, Set.of("COLLECTION")));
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
