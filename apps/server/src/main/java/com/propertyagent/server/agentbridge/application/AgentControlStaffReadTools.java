package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class AgentControlStaffReadTools implements StaffReadToolSource {
    private static final List<Tool> TOOLS = List.of(
            new Tool("agent_controls", "查看 Agent 控制范围与暂停状态", ADMIN_STAFF,
                    Map.of("scopeType", "控制范围 AGENT/OWNER/CONVERSATION/COLLECTION"))
    );

    private final AgentControlManagementService controls;

    AgentControlStaffReadTools(AgentControlManagementService controls) {
        this.controls = controls;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        var result = controls.list(enumValue(filters, "scopeType", ScopeType.class), offset(page), LIMIT);
        return List.of(page("Agent 控制状态", "admin-agent-controls", columns("scope", "范围类型", "state", "状态",
                        "time", "操作时间"), result.items().stream().map(item -> row(null, "scope", item.scopeType(),
                        "state", item.state(), "time", item.operatedAt())).toList(), result.total(), page));
    }
}
