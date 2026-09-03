package com.propertyagent.server.agentbridge.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Dashboard 暂停 Agent 指标贡献者（M8-4d）。
 *
 * <p>查询当前 Tenant 的 PAUSED 控制项列表。</p>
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
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            LambdaQueryWrapper<AgentControl> wrapper = new LambdaQueryWrapper<AgentControl>()
                    .eq(AgentControl::getTenantId, context.tenantId())
                    .eq(AgentControl::getCommunityId, context.communityId())
                    .eq(AgentControl::getState, AgentControl.STATE_PAUSED);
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

    public record PausedAgentItem(String scopeName, String reason) {}
}
