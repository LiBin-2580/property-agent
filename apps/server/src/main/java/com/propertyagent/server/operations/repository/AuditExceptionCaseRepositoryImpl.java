package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditExceptionCase;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AuditExceptionCaseRepositoryImpl implements AuditExceptionCaseRepository {

    private final AuditExceptionCaseMapper mapper;

    public AuditExceptionCaseRepositoryImpl(AuditExceptionCaseMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public int insertIfAbsent(AuditExceptionCase row) {
        return mapper.insertIfAbsent(row);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuditExceptionCase> findById(UUID tenantId, UUID communityId, UUID caseId) {
        return Optional.ofNullable(mapper.selectById(tenantId, communityId, caseId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuditExceptionCase> findBySourceEvent(UUID tenantId, UUID communityId, UUID sourceAuditEventId) {
        return Optional.ofNullable(mapper.selectBySourceEvent(tenantId, communityId, sourceAuditEventId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditExceptionCase> page(UUID tenantId, UUID communityId, List<String> statuses,
                                         UUID assigneeActorId, boolean unassigned, boolean excludeSecurity,
                                         long offset, int limit) {
        return mapper.selectPage(tenantId, communityId, statuses, assigneeActorId, unassigned,
                excludeSecurity, offset, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(UUID tenantId, UUID communityId, List<String> statuses,
                      UUID assigneeActorId, boolean unassigned, boolean excludeSecurity) {
        return mapper.countPage(tenantId, communityId, statuses, assigneeActorId, unassigned,
                excludeSecurity);
    }

    @Override
    public int update(AuditExceptionCase row, long expectedVersion) {
        return mapper.updateWithVersion(row, expectedVersion);
    }
}
