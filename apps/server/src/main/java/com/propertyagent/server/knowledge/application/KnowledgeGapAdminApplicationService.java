package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.dto.KnowledgeGapPage;
import com.propertyagent.server.knowledge.dto.KnowledgeGapPage.GapItem;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository.GapRow;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 脱敏知识缺口中心管理服务（P018 Phase 2，Q5/Q9，仅 ROLE-001）。
 */
@Service
public class KnowledgeGapAdminApplicationService {

    private static final Set<String> VALID_STATUSES = Set.of("OPEN", "RESOLVED", "IGNORED", "ARCHIVED", "ALL");

    private final KnowledgeGapRepository gaps;
    private final KnowledgeArticleRepository articles;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService auditEvents;

    public KnowledgeGapAdminApplicationService(
            KnowledgeGapRepository gaps,
            KnowledgeArticleRepository articles,
            KnowledgeReadAccessService readAccess,
            AuditEventService auditEvents) {
        this.gaps = gaps;
        this.articles = articles;
        this.readAccess = readAccess;
        this.auditEvents = auditEvents;
    }

    /** 缺口分页列表（默认 status=OPEN，REPEATABLE_READ 共快照，按高频+最近排序）。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeGapPage listGaps(String statusParam, String audienceParam, String keyword,
                                     String offsetParam, String limitParam) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可查看知识缺口").context();
        String status = validateStatus(statusParam);
        String audience = validateAudience(audienceParam);
        long offset = parseOffset(offsetParam);
        int limit = parseLimit(limitParam);
        String normalizedKeyword = (keyword == null || keyword.isBlank()) ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.length() > 200) {
            throw validationFailed();
        }

        long total = gaps.countGaps(ctx.tenantId(), ctx.communityId(), status, audience, normalizedKeyword);
        List<GapRow> rows = gaps.listGaps(ctx.tenantId(), ctx.communityId(), status, audience,
                normalizedKeyword, offset, limit);
        if (rows.isEmpty()) {
            return new KnowledgeGapPage(offset, limit, total, List.of());
        }
        Map<UUID, List<UUID>> pendingByGap = gaps.findPendingProposalArticleIds(
                ctx.tenantId(), ctx.communityId(), rows.stream().map(GapRow::id).toList());
        List<GapItem> items = rows.stream()
                .map(row -> new GapItem(
                        row.id(),
                        row.audience(),
                        row.sampleQuestionRedacted(),
                        row.agentType(),
                        row.occurrenceCount(),
                        row.lastSeenAt(),
                        row.status(),
                        row.resolvedArticleId(),
                        row.resolvedArticleTitle(),
                        row.archivedAt(),
                        pendingByGap.getOrDefault(row.id(), List.of()),
                        row.createdAt()))
                .toList();
        return new KnowledgeGapPage(offset, limit, total, items);
    }

    /** 忽略 OPEN 缺口（后续同指纹复发保持静默）。 */
    @Transactional
    public void ignoreGap(UUID gapId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可处置知识缺口").context();
        gaps.lockCommunityGapWrites(ctx.tenantId(), ctx.communityId());
        GapRow gap = gaps.findById(ctx.tenantId(), ctx.communityId(), gapId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识缺口不存在"));
        if (!"OPEN".equals(gap.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅 OPEN 状态缺口可忽略");
        }
        if (gaps.markIgnored(ctx.tenantId(), ctx.communityId(), gapId) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "缺口状态已变更，请刷新后重试");
        }
        audit(ctx, gapId, "KNOWLEDGE_GAP_IGNORED", "OPEN", "IGNORED", Map.of());
    }

    /** 恢复 IGNORED/RESOLVED/ARCHIVED 缺口为 OPEN（受 200 条 OPEN 上限保护）。 */
    @Transactional
    public void reopenGap(UUID gapId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可恢复知识缺口").context();
        gaps.lockCommunityGapWrites(ctx.tenantId(), ctx.communityId());
        GapRow gap = gaps.findById(ctx.tenantId(), ctx.communityId(), gapId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识缺口不存在"));
        if ("OPEN".equals(gap.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "该知识缺口已处于 OPEN 状态");
        }
        if (gaps.countOpenGaps(ctx.tenantId(), ctx.communityId()) >= KnowledgeGapServiceImpl.MAX_OPEN_GAPS) {
            throw new BusinessException("GAP_OPEN_LIMIT_EXCEEDED", HttpStatus.CONFLICT,
                    "当前小区待处理缺口已达 200 条上限，请先处理部分缺口");
        }
        if (gaps.markReopened(ctx.tenantId(), ctx.communityId(), gapId) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "缺口状态已变更，请刷新后重试");
        }
        audit(ctx, gapId, "KNOWLEDGE_GAP_REOPENED", gap.status(), "OPEN", Map.of());
    }

    /** 手动关联已发布知识页并标记缺口 RESOLVED。 */
    @Transactional
    public void resolveGap(UUID gapId, UUID articleId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可解决知识缺口").context();
        gaps.lockCommunityGapWrites(ctx.tenantId(), ctx.communityId());
        GapRow gap = gaps.findById(ctx.tenantId(), ctx.communityId(), gapId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识缺口不存在"));
        KnowledgeArticle article = articles.lockArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "目标知识页不存在"));
        if (!"PUBLISHED".equals(article.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅可关联已发布的知识页");
        }
        if (gaps.markResolved(ctx.tenantId(), ctx.communityId(), gapId, articleId) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "缺口状态已变更，请刷新后重试");
        }
        audit(ctx, gapId, "KNOWLEDGE_GAP_RESOLVED", gap.status(), "RESOLVED",
                Map.of("resolvedArticleId", articleId.toString()));
    }

    private void audit(TenantContext ctx, UUID gapId, String action,
                       String fromState, String toState, Map<String, Object> context) {
        auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null, null, action, "L2", "knowledge_gap", gapId,
                fromState, toState, AuditEventService.RESULT_SUCCESS, null, null, context));
    }

    private static String validateStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return "OPEN";
        }
        if (!VALID_STATUSES.contains(raw)) {
            throw validationFailed();
        }
        return "ALL".equals(raw) ? null : raw;
    }

    private static String validateAudience(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!KnowledgeAudienceRule.KNOWN_AUDIENCES.contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private static long parseOffset(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    private static int parseLimit(String raw) {
        if (raw == null || raw.isBlank()) {
            return 20;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < 1 || value > 100) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    private static BusinessException validationFailed() {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "知识缺口查询参数无效");
    }
}
