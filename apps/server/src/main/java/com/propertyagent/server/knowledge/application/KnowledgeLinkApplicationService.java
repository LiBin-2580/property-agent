package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.dto.KnowledgeLinkCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeLinksResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeLinksResponse.LinkItem;
import com.propertyagent.server.knowledge.dto.KnowledgeLinksResponse.PeerArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository.DirectedEdge;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository.LinkRow;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository.LinkWithPeerRow;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 知识页双向链接查询与关系治理应用服务（P018 Phase 2，Q4/Q8）。
 */
@Service
public class KnowledgeLinkApplicationService {

    private static final Set<String> ACYCLIC_RELATIONS = Set.of("SUPERSEDES", "PREREQUISITE");
    private static final Set<String> VALID_RELATIONS =
            Set.of("RELATED", "PREREQUISITE", "SUPERSEDES", "SEE_ALSO");

    private final KnowledgeArticleRepository articles;
    private final KnowledgeAudienceRepository audiences;
    private final KnowledgeLinkRepository links;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService auditEvents;

    public KnowledgeLinkApplicationService(
            KnowledgeArticleRepository articles,
            KnowledgeAudienceRepository audiences,
            KnowledgeLinkRepository links,
            KnowledgeReadAccessService readAccess,
            AuditEventService auditEvents) {
        this.articles = articles;
        this.audiences = audiences;
        this.links = links;
        this.readAccess = readAccess;
        this.auditEvents = auditEvents;
    }

    /** 双向链接列表（ROLE-002/003 仅返回 ACTIVE 且对端同样对其可见的 PUBLISHED 页，防存在性泄漏）。 */
    @Transactional(readOnly = true)
    public KnowledgeLinksResponse listLinks(UUID articleId) {
        KnowledgeReadAccessService.ReadAccess access = readAccess.resolve();
        TenantContext ctx = access.context();
        KnowledgeArticle article = articles.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在"));
        if (!access.manager()) {
            boolean visible = "PUBLISHED".equals(article.getStatus())
                    && readAccess.canView(access, audiences.list(ctx.tenantId(), ctx.communityId(), articleId));
            if (!visible) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
            }
        }
        List<LinkWithPeerRow> outgoingRows = links.listOutgoing(ctx.tenantId(), ctx.communityId(), articleId);
        List<LinkWithPeerRow> incomingRows = links.listIncoming(ctx.tenantId(), ctx.communityId(), articleId);
        if (access.manager()) {
            return new KnowledgeLinksResponse(
                    outgoingRows.stream().map(KnowledgeLinkApplicationService::toItem).toList(),
                    incomingRows.stream().map(KnowledgeLinkApplicationService::toItem).toList());
        }
        Set<UUID> candidatePeerIds = new HashSet<>();
        for (LinkWithPeerRow row : outgoingRows) {
            if ("ACTIVE".equals(row.status()) && "PUBLISHED".equals(row.peerStatus())) {
                candidatePeerIds.add(row.peerId());
            }
        }
        for (LinkWithPeerRow row : incomingRows) {
            if ("ACTIVE".equals(row.status()) && "PUBLISHED".equals(row.peerStatus())) {
                candidatePeerIds.add(row.peerId());
            }
        }
        Map<UUID, List<KnowledgeAudienceRule>> peerAudiences = candidatePeerIds.isEmpty()
                ? Map.of()
                : audiences.listByArticleIds(ctx.tenantId(), ctx.communityId(), candidatePeerIds);
        return new KnowledgeLinksResponse(
                filterForNonManager(outgoingRows, access, peerAudiences),
                filterForNonManager(incomingRows, access, peerAudiences));
    }

    /** 手动新增或重新激活链接（仅 ROLE-001；允许草稿页预连；SUPERSEDES/PREREQUISITE 防环）。 */
    @Transactional
    public LinkItem createLink(UUID articleId, KnowledgeLinkCreateRequest request) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可维护知识页链接").context();
        if (request == null || request.toArticleId() == null || !VALID_RELATIONS.contains(request.relation())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "链接参数无效");
        }
        if (articleId.equals(request.toArticleId())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "不能建立指向自身的链接");
        }
        articles.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "源知识页不存在"));
        KnowledgeArticle target = articles.findArticleInScope(
                        ctx.tenantId(), ctx.communityId(), request.toArticleId())
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "目标知识页不存在"));

        String label = blankToNull(request.label());
        links.lockCommunityLinks(ctx.tenantId(), ctx.communityId());
        if (ACYCLIC_RELATIONS.contains(request.relation())) {
            assertNoCycle(ctx.tenantId(), ctx.communityId(), request.relation(),
                    articleId, request.toArticleId());
        }

        LinkRow existing = links.findByKey(ctx.tenantId(), ctx.communityId(),
                articleId, request.toArticleId(), request.relation()).orElse(null);
        UUID linkId;
        String fromState = null;
        if (existing != null) {
            if ("ACTIVE".equals(existing.status())) {
                throw new BusinessException("LINK_ALREADY_EXISTS", HttpStatus.CONFLICT, "相同知识页关系已存在");
            }
            fromState = existing.status();
            links.reactivateToActive(ctx.tenantId(), ctx.communityId(), existing.id(), label);
            linkId = existing.id();
        } else {
            linkId = links.insertActive(ctx.tenantId(), ctx.communityId(),
                    articleId, request.toArticleId(), request.relation(), label);
        }
        LinkRow saved = links.findById(ctx.tenantId(), ctx.communityId(), linkId).orElseThrow();
        audit(ctx, articleId, "KNOWLEDGE_LINK_CREATED", fromState, "ACTIVE",
                Map.of("linkId", linkId.toString(), "toArticleId", request.toArticleId().toString(),
                        "relation", request.relation()));
        return new LinkItem(saved.id(), saved.relation(), saved.status(), saved.label(),
                saved.curationJobId(), saved.createdAt(),
                new PeerArticle(target.getId(), target.getSlug(), target.getTitle(),
                        target.getCategory(), target.getPageType(), target.getStatus()));
    }

    /** 批准 PROPOSED 链接转 ACTIVE（仅 ROLE-001；先加单小区锁再重读状态，SUPERSEDES/PREREQUISITE 防环）。 */
    @Transactional
    public void approveLink(UUID articleId, UUID linkId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可审批提案链接").context();
        links.lockCommunityLinks(ctx.tenantId(), ctx.communityId());
        LinkRow link = requireLinkForArticle(ctx, articleId, linkId);
        if (!"PROPOSED".equals(link.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅提案中的链接可批准");
        }
        if (ACYCLIC_RELATIONS.contains(link.relation())) {
            assertNoCycle(ctx.tenantId(), ctx.communityId(), link.relation(),
                    link.fromArticleId(), link.toArticleId());
        }
        if (links.updateStatusFromProposed(ctx.tenantId(), ctx.communityId(), linkId, "ACTIVE") != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "链接状态已变更，请刷新后重试");
        }
        audit(ctx, articleId, "KNOWLEDGE_LINK_APPROVED", "PROPOSED", "ACTIVE",
                Map.of("linkId", linkId.toString(), "fromArticleId", link.fromArticleId().toString(),
                        "toArticleId", link.toArticleId().toString(), "relation", link.relation()));
    }

    /** 拒绝 PROPOSED 链接置 REJECTED（留痕防后续策展重复建议；仅 ROLE-001）。 */
    @Transactional
    public void rejectLink(UUID articleId, UUID linkId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可拒绝提案链接").context();
        links.lockCommunityLinks(ctx.tenantId(), ctx.communityId());
        LinkRow link = requireLinkForArticle(ctx, articleId, linkId);
        if (!"PROPOSED".equals(link.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅提案中的链接可拒绝");
        }
        if (links.updateStatusFromProposed(ctx.tenantId(), ctx.communityId(), linkId, "REJECTED") != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "链接状态已变更，请刷新后重试");
        }
        audit(ctx, articleId, "KNOWLEDGE_LINK_REJECTED", "PROPOSED", "REJECTED",
                Map.of("linkId", linkId.toString(), "fromArticleId", link.fromArticleId().toString(),
                        "toArticleId", link.toArticleId().toString(), "relation", link.relation()));
    }

    /** 物理移除已生效（ACTIVE）链接（仅 ROLE-001；PROPOSED 请拒绝，REJECTED 留痕不可物理删）。 */
    @Transactional
    public void deleteLink(UUID articleId, UUID linkId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可删除知识页链接").context();
        links.lockCommunityLinks(ctx.tenantId(), ctx.communityId());
        LinkRow link = requireLinkForArticle(ctx, articleId, linkId);
        if (!"ACTIVE".equals(link.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "仅已生效链接可移除；待审提案请执行拒绝，已拒绝留痕不可物理删除");
        }
        if (links.deleteActiveById(ctx.tenantId(), ctx.communityId(), linkId) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "链接状态已变更，请刷新后重试");
        }
        audit(ctx, articleId, "KNOWLEDGE_LINK_DELETED", "ACTIVE", "DELETED",
                Map.of("linkId", linkId.toString(), "fromArticleId", link.fromArticleId().toString(),
                        "toArticleId", link.toArticleId().toString(), "relation", link.relation()));
    }

    private LinkRow requireLinkForArticle(TenantContext ctx, UUID articleId, UUID linkId) {
        LinkRow link = links.findById(ctx.tenantId(), ctx.communityId(), linkId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "链接不存在"));
        if (!articleId.equals(link.fromArticleId()) && !articleId.equals(link.toArticleId())) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "链接不属于当前知识页");
        }
        return link;
    }

    /** 若存在从 toArticleId 到 fromArticleId 的 ACTIVE 有向路径，则加入 from→to 将成环。 */
    private void assertNoCycle(UUID tenantId, UUID communityId, String relation,
                               UUID fromArticleId, UUID toArticleId) {
        List<DirectedEdge> edges = links.listActiveDirectedEdges(tenantId, communityId, relation);
        Map<UUID, List<UUID>> adj = new HashMap<>();
        for (DirectedEdge edge : edges) {
            adj.computeIfAbsent(edge.fromArticleId(), ignored -> new ArrayList<>()).add(edge.toArticleId());
        }
        Deque<UUID> queue = new ArrayDeque<>();
        Set<UUID> visited = new HashSet<>();
        queue.add(toArticleId);
        visited.add(toArticleId);
        while (!queue.isEmpty()) {
            UUID current = queue.poll();
            if (current.equals(fromArticleId)) {
                throw new BusinessException("LINK_CYCLE_CONFLICT", HttpStatus.CONFLICT,
                        relation + " 关系禁止形成循环依赖");
            }
            for (UUID next : adj.getOrDefault(current, List.of())) {
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
    }

    private List<LinkItem> filterForNonManager(List<LinkWithPeerRow> rows,
                                               KnowledgeReadAccessService.ReadAccess access,
                                               Map<UUID, List<KnowledgeAudienceRule>> peerAudiences) {
        List<LinkItem> visible = new ArrayList<>();
        for (LinkWithPeerRow row : rows) {
            if (!"ACTIVE".equals(row.status()) || !"PUBLISHED".equals(row.peerStatus())) {
                continue;
            }
            if (readAccess.canView(access, peerAudiences.getOrDefault(row.peerId(), List.of()))) {
                visible.add(toItem(row));
            }
        }
        return visible;
    }

    private static LinkItem toItem(LinkWithPeerRow row) {
        return new LinkItem(
                row.id(), row.relation(), row.status(), row.label(),
                row.curationJobId(), row.createdAt(),
                new PeerArticle(row.peerId(), row.peerSlug(), row.peerTitle(),
                        row.peerCategory(), row.peerPageType(), row.peerStatus()));
    }

    private void audit(TenantContext ctx, UUID articleId, String action,
                       String fromState, String toState, Map<String, Object> context) {
        Map<String, Object> payload = new LinkedHashMap<>(context);
        auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null, null, action, "L2", "knowledge_article", articleId,
                fromState, toState, AuditEventService.RESULT_SUCCESS, null, null, payload));
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
