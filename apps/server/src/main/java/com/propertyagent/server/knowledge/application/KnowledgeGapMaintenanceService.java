package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 知识缺口维护服务（P018 §5.2.4）。
 *
 * <p>独立 bean 保证调度器调用时经过事务代理：{@code KnowledgeJdbcScope} 的
 * {@code set_config(..., true)} 是事务局部 GUC，无事务会导致 RLS 过滤掉全部行。</p>
 */
@Service
public class KnowledgeGapMaintenanceService {

    private final KnowledgeGapRepository repository;

    public KnowledgeGapMaintenanceService(KnowledgeGapRepository repository) {
        this.repository = repository;
    }

    /** 归档超过 90 天未再触发的 {@code OPEN} 缺口。 */
    @Transactional
    public int archiveStaleOpenGaps(UUID tenantId, UUID communityId) {
        return repository.archiveStaleOpenGaps(tenantId, communityId,
                (int) KnowledgeGapRepository.RETENTION.toDays());
    }
}
