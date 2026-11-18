package com.propertyagent.server.agentbridge.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Dashboard 暂停 Agent 指标贡献者（M8-4d）。
 *
 * <p>查询当前 Tenant 的 PAUSED 控制项列表，按角色域过滤：
 * ROLE-001 全域；ROLE-002 可见 AGENT+CONVERSATION；ROLE-003 可见 COLLECTION；
 * ROLE-004 无 Agent 控制项。</p>
 */
@Component
public class PausedAgentsContributor implements DashboardMetricContributor {

    private final AgentControlMapper agentControlMapper;

    public PausedAgentsContributor(AgentControlMapper agentControlMapper) {
        this.agentControlMapper = agentControlMapper;
    }

    @Override
    public String metricKey() {
        return "pausedAgents";
    }

    @Override
    public boolean isApplicable(DashboardContext context) {
        return hasVisibleScopeTypes(resolveAllowedScopeTypes(context.roles()));
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            Set<String> allowedScopeTypes = resolveAllowedScopeTypes(context.roles());
            if (!hasVisibleScopeTypes(allowedScopeTypes)) {
                return DashboardMetricResult.success(List.of());
            }

            LambdaQueryWrapper<AgentControl> wrapper = new LambdaQueryWrapper<AgentControl>()
                    .eq(AgentControl::getTenantId, context.tenantId())
                    .eq(AgentControl::getCommunityId, context.communityId())
                    .eq(AgentControl::getState, AgentControl.STATE_PAUSED);

            if (allowedScopeTypes != null) {
                wrapper.in(AgentControl::getScopeType, allowedScopeTypes);
            }

            List<AgentControl> paused = agentControlMapper.selectList(wrapper);

            List<PausedAgentItem> items = paused.stream()
                    .map(ac -> new PausedAgentItem(
                            ac.getScopeType() + ":" + ac.getScopeId(),
                            ac.getReason()))
                    .toList();
            return DashboardMetricResult.success(items);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }

    private static boolean hasVisibleScopeTypes(Set<String> allowedScopeTypes) {
        return allowedScopeTypes == null || !allowedScopeTypes.isEmpty();
    }

    /**
     * 按角色返回可见的 scopeType 集合。null = 全域（ROLE-001）。
     */
    private static Set<String> resolveAllowedScopeTypes(Set<String> roles) {
        if (roles.contains("ROLE-001")) return null; // 全域

        Set<String> scopes = new HashSet<>();
        if (roles.contains("ROLE-002")) {
            scopes.add(AgentControl.SCOPE_CONVERSATION);
        }
        if (roles.contains("ROLE-003")) {
            scopes.add(AgentControl.SCOPE_COLLECTION);
        }
        // ROLE-004 无 Agent 控制项
        return scopes;
    }

    public record PausedAgentItem(String scopeName, String reason) {}
}
