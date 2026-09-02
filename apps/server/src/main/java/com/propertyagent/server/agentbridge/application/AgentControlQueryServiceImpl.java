package com.propertyagent.server.agentbridge.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * AgentControlQueryService 实现（P006-M4-3，selectList 纪律）。
 *
 * <p>查询指定范围是否存在 PAUSED 记录，RLS 自动注入租户过滤。</p>
 */
@Service
@Transactional(readOnly = true)
public class AgentControlQueryServiceImpl implements AgentControlQueryService {

    private final AgentControlMapper agentControlMapper;

    public AgentControlQueryServiceImpl(AgentControlMapper agentControlMapper) {
        this.agentControlMapper = agentControlMapper;
    }

    @Override
    public boolean isPaused(ScopeType scopeType, UUID scopeId) {
        LambdaQueryWrapper<AgentControl> wrapper = new LambdaQueryWrapper<AgentControl>()
                .eq(AgentControl::getScopeType, scopeType.name())
                .eq(AgentControl::getScopeId, scopeId)
                .eq(AgentControl::getState, AgentControl.STATE_PAUSED);
        return !agentControlMapper.selectList(wrapper).isEmpty();
    }
}
