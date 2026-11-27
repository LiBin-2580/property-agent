package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeGapService;
import com.propertyagent.server.knowledge.domain.KnowledgeGapRedactor;
import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * 知识缺口写入实现（P018 §5.2.4）。
 *
 * <p>严格幂等：单小区缺口写入先经事务级 advisory lock 串行化，再按
 * 「出现记录存在性 → 缺口计数」顺序写入；{@code knowledge_gap_occurrence} 的
 * {@code (tenant_id, community_id, agent_run_id)} 唯一键是最后一道兜底，保证
 * {@code occurrence_count} 每个 Run 只加 1，且 {@code OPEN} 上限在并发下不被突破。</p>
 */
@Service
public class KnowledgeGapServiceImpl implements KnowledgeGapService {

    /** 单小区 {@code OPEN} 缺口上限（满额后仅既有指纹继续累加）。 */
    static final int MAX_OPEN_GAPS = 200;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapServiceImpl.class);

    private final KnowledgeGapRepository repository;

    public KnowledgeGapServiceImpl(KnowledgeGapRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public boolean recordOccurrence(KnowledgeGapOccurrence occurrence) {
        if (occurrence == null || occurrence.tenantId() == null || occurrence.communityId() == null
                || occurrence.agentRunId() == null || occurrence.audience() == null) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "知识缺口记录缺少可信双域、受众或 Agent Run");
        }
        UUID tenantId = occurrence.tenantId();
        UUID communityId = occurrence.communityId();
        UUID agentRunId = occurrence.agentRunId();

        // 单小区缺口写入在此串行化：同 Run 重试与 200 上限临界并发都不会重复计数/越界。
        repository.lockCommunityGapWrites(tenantId, communityId);
        if (repository.findOccurrenceGapId(tenantId, communityId, agentRunId).isPresent()) {
            return false;
        }

        String redacted = KnowledgeGapRedactor.redact(occurrence.question());
        String fingerprint = KnowledgeGapRedactor.fingerprint(occurrence.question());
        Optional<UUID> gapId = repository.upsertGap(tenantId, communityId,
                occurrence.audience(), fingerprint, redacted, occurrence.agentType(), MAX_OPEN_GAPS);
        if (gapId.isEmpty()) {
            // 达上限且为新指纹：不溢出新增，保留运营告警直到人工处理或归档释放额度。
            log.warn("ops_alert event=knowledge_gap_cap status=reached tenantId={} communityId={}"
                            + " audience={} agentType={} reason={}",
                    tenantId, communityId, occurrence.audience(), occurrence.agentType(),
                    occurrence.reason());
            return false;
        }
        repository.insertOccurrence(tenantId, communityId, gapId.get(), agentRunId);
        log.info("knowledge_gap_recorded tenantId={} communityId={} gapId={} agentRunId={}"
                        + " reason={} redactedLength={}",
                tenantId, communityId, gapId.get(), agentRunId, occurrence.reason(),
                redacted.length());
        return true;
    }
}
