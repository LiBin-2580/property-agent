package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.customerservice.domain.IdempotencyRecord;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 幂等记录仓库实现（MyBatis-Plus，ADR-011；复用共享表，M2-3 同构实现）。
 *
 * <p>并发安全：首次请求 INSERT 抢占 RUNNING 记录，DuplicateKeyException
 * 即重复请求（System Design §9.1）；查询一律 selectList（P003 §12 发现 1）。
 * 显式 bean 名避免与 importjob 同名类冲突（两模块各自访问共享表）。</p>
 */
@Repository("conversationIdempotencyRepositoryImpl")
public class IdempotencyRepositoryImpl implements IdempotencyRepository {

    private final ConversationIdempotencyMapper idempotencyMapper;

    public IdempotencyRepositoryImpl(ConversationIdempotencyMapper idempotencyMapper) {
        this.idempotencyMapper = idempotencyMapper;
    }

    @Override
    public Optional<IdempotencyRecord> findByKey(UUID tenantId, String key) {
        return idempotencyMapper.selectList(new LambdaQueryWrapper<IdempotencyRecord>()
                        .eq(IdempotencyRecord::getTenantId, tenantId)
                        .eq(IdempotencyRecord::getKey, key)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public boolean tryInsertRunning(UUID tenantId, String key, String requestHash,
                                    Instant now, Instant expiresAt) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.setTenantId(tenantId);
        record.setKey(key);
        record.setRequestHash(requestHash);
        record.setStatus(IdempotencyRecord.STATUS_RUNNING);
        record.setCreatedAt(now);
        record.setExpiresAt(expiresAt);
        try {
            idempotencyMapper.insert(record);
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    @Override
    public int complete(UUID tenantId, String key, String responseJson, Instant now) {
        return idempotencyMapper.complete(tenantId, key, responseJson);
    }

    @Override
    public int deleteExpired(Instant now) {
        return idempotencyMapper.delete(new LambdaUpdateWrapper<IdempotencyRecord>()
                .lt(IdempotencyRecord::getExpiresAt, now));
    }
}