package com.propertyagent.server.agentbridge.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * AgentRun Repository 实现（编码约定 §2.6）。
 *
 * <p>全部查询用 selectList 封装为 Optional，遵守 P004 selectOne 纪律
 * （确需单条时用 selectList 取首元素，防止 RLS 上下文缺失 0 行崩溃）。</p>
 */
@Repository
public class AgentRunRepositoryImpl implements AgentRunRepository {

    private final AgentRunMapper agentRunMapper;

    public AgentRunRepositoryImpl(AgentRunMapper agentRunMapper) {
        this.agentRunMapper = agentRunMapper;
    }

    @Override
    public void insert(AgentRun agentRun) {
        agentRunMapper.insert(agentRun);
    }

    @Override
    public int updateById(AgentRun agentRun) {
        return agentRunMapper.updateById(agentRun);
    }

    @Override
    public Optional<AgentRun> findByAgentRunId(UUID tenantId, UUID agentRunId) {
        LambdaQueryWrapper<AgentRun> wrapper = new LambdaQueryWrapper<AgentRun>()
                .eq(AgentRun::getTenantId, tenantId)
                .eq(AgentRun::getAgentRunId, agentRunId);
        return agentRunMapper.selectList(wrapper).stream().findFirst();
    }

    @Override
    public List<AgentRun> selectByAgentRunId(UUID agentRunId) {
        LambdaQueryWrapper<AgentRun> wrapper = new LambdaQueryWrapper<AgentRun>()
                .eq(AgentRun::getAgentRunId, agentRunId);
        return agentRunMapper.selectList(wrapper);
    }

    @Override
    public Optional<AgentRun> findByRegistrationKey(UUID tenantId, String agentType, String registrationKey) {
        LambdaQueryWrapper<AgentRun> wrapper = new LambdaQueryWrapper<AgentRun>()
                .eq(AgentRun::getTenantId, tenantId)
                .eq(AgentRun::getAgentType, agentType)
                .eq(AgentRun::getRegistrationKey, registrationKey);
        return agentRunMapper.selectList(wrapper).stream().findFirst();
    }

    @Override
    public List<AgentRun> claimForDispatch(Instant now, int limit) {
        return agentRunMapper.claimForDispatch(now, limit);
    }

    @Override
    public int markRunning(UUID id, Instant now, Instant leaseEnd) {
        return agentRunMapper.markRunning(id, now, leaseEnd);
    }

    @Override
    public List<AgentRun> claimForPoll(Instant now, int limit) {
        return agentRunMapper.claimForPoll(now, limit);
    }

    @Override
    public int extendLease(UUID id, Instant now, Instant leaseEnd) {
        return agentRunMapper.extendLease(id, now, leaseEnd);
    }

    @Override
    public int markTerminal(UUID id, String status, String lastError, Instant now) {
        return agentRunMapper.markTerminal(id, status, lastError, now);
    }
}
