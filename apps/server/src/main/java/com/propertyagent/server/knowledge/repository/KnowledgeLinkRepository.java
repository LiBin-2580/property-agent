package com.propertyagent.server.knowledge.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 知识页双向链接仓库（P018 Phase 1 激活 + Phase 2 双向查询与治理）。
 *
 * <p>方向锁定：{@code SUPERSEDES} 为新页 {@code from} → 旧页 {@code to}；
 * {@code PREREQUISITE} 为当前页 {@code from} → 前置页 {@code to}。所有读写显式携带
 * {@code (tenant_id, community_id)} 与事务局部 RLS GUC。</p>
 */
@Repository
public class KnowledgeLinkRepository {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeLinkRepository.class);
    private static final Set<String> ACYCLIC_RELATIONS = Set.of("SUPERSEDES", "PREREQUISITE");

    public record LinkRow(
            UUID id,
            UUID fromArticleId,
            UUID toArticleId,
            String relation,
            String status,
            String label,
            UUID curationJobId,
            Instant createdAt) {
    }

    public record LinkWithPeerRow(
            UUID id,
            UUID fromArticleId,
            UUID toArticleId,
            String relation,
            String status,
            String label,
            UUID curationJobId,
            Instant createdAt,
            UUID peerId,
            String peerSlug,
            String peerTitle,
            String peerCategory,
            String peerPageType,
            String peerStatus) {
    }

    public record DirectedEdge(UUID fromArticleId, UUID toArticleId) {
    }

    private final JdbcTemplate jdbc;

    public KnowledgeLinkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 发布事务内将对端已 PUBLISHED 的 {@code PROPOSED} 链接防环转 {@code ACTIVE}。
     *
     * <p>对 {@code SUPERSEDES}/{@code PREREQUISITE} 先获取单小区咨询锁并校验有向无环图，
     * 成环的提案链接保持 {@code PROPOSED} 不得破坏 DAG 不变量。</p>
     *
     * @return 转正行数
     */
    public int activateProposedLinks(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        lockCommunityLinks(tenantId, communityId);
        List<LinkRow> candidates = jdbc.query("""
                SELECT l.id, l.from_article_id, l.to_article_id, l.relation, l.status, l.label,
                       l.curation_job_id, l.created_at
                  FROM knowledge_link l
                 WHERE l.tenant_id = ? AND l.community_id = ?
                   AND l.status = 'PROPOSED'
                   AND (l.from_article_id = ? OR l.to_article_id = ?)
                   AND EXISTS (
                       SELECT 1 FROM knowledge_article peer
                        WHERE peer.tenant_id = l.tenant_id AND peer.community_id = l.community_id
                          AND peer.id = CASE WHEN l.from_article_id = ? THEN l.to_article_id
                                             ELSE l.from_article_id END
                          AND peer.status = 'PUBLISHED')
                 ORDER BY l.created_at, l.id
                """, (rs, rowNum) -> mapRow(rs), tenantId, communityId, articleId, articleId, articleId);
        if (candidates.isEmpty()) {
            return 0;
        }
        Map<String, Map<UUID, List<UUID>>> graphByRelation = new HashMap<>();
        int activated = 0;
        for (LinkRow link : candidates) {
            if (ACYCLIC_RELATIONS.contains(link.relation())) {
                Map<UUID, List<UUID>> adj = graphByRelation.computeIfAbsent(link.relation(), rel -> {
                    Map<UUID, List<UUID>> map = new HashMap<>();
                    for (DirectedEdge edge : listActiveDirectedEdges(tenantId, communityId, rel)) {
                        map.computeIfAbsent(edge.fromArticleId(), ignored -> new ArrayList<>())
                                .add(edge.toArticleId());
                    }
                    return map;
                });
                if (hasDirectedPath(adj, link.toArticleId(), link.fromArticleId())) {
                    log.warn("跳过成环提案链接自动转正 linkId={} relation={} from={} to={}",
                            link.id(), link.relation(), link.fromArticleId(), link.toArticleId());
                    continue;
                }
                if (updateStatusFromProposed(tenantId, communityId, link.id(), "ACTIVE") == 1) {
                    adj.computeIfAbsent(link.fromArticleId(), ignored -> new ArrayList<>())
                            .add(link.toArticleId());
                    activated++;
                }
            } else if (updateStatusFromProposed(tenantId, communityId, link.id(), "ACTIVE") == 1) {
                activated++;
            }
        }
        return activated;
    }

    private static boolean hasDirectedPath(Map<UUID, List<UUID>> adj, UUID start, UUID target) {
        if (start.equals(target)) {
            return true;
        }
        Deque<UUID> queue = new ArrayDeque<>();
        Set<UUID> visited = new HashSet<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty()) {
            UUID current = queue.poll();
            for (UUID next : adj.getOrDefault(current, List.of())) {
                if (next.equals(target)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    /** 策展提案链接：落 {@code PROPOSED}，重复关系幂等跳过（包含历史 REJECTED 留痕）。 */
    public int insertProposed(UUID tenantId, UUID communityId, UUID fromArticleId, UUID toArticleId,
                              String relation, String label, UUID curationJobId) {
        if (fromArticleId.equals(toArticleId)) {
            return 0;
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                INSERT INTO knowledge_link
                    (id, tenant_id, community_id, from_article_id, to_article_id, relation,
                     status, curation_job_id, label)
                VALUES (?, ?, ?, ?, ?, ?, 'PROPOSED', ?, ?)
                ON CONFLICT (tenant_id, community_id, from_article_id, to_article_id, relation)
                DO NOTHING
                """, UUID.randomUUID(), tenantId, communityId, fromArticleId, toArticleId, relation,
                curationJobId, label);
    }

    /** 出链列表（from_article_id = articleId），附带对端知识页摘要。 */
    public List<LinkWithPeerRow> listOutgoing(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT l.id, l.from_article_id, l.to_article_id, l.relation, l.status, l.label,
                       l.curation_job_id, l.created_at,
                       p.id AS peer_id, p.slug AS peer_slug, p.title AS peer_title,
                       p.category AS peer_category, p.page_type AS peer_page_type, p.status AS peer_status
                  FROM knowledge_link l
                  JOIN knowledge_article p
                    ON p.tenant_id = l.tenant_id AND p.community_id = l.community_id
                   AND p.id = l.to_article_id
                 WHERE l.tenant_id = ? AND l.community_id = ? AND l.from_article_id = ?
                 ORDER BY l.status, l.relation, p.title, l.id
                """, (rs, rowNum) -> mapWithPeer(rs), tenantId, communityId, articleId);
    }

    /** 入向反链列表（to_article_id = articleId），附带对端知识页摘要。 */
    public List<LinkWithPeerRow> listIncoming(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT l.id, l.from_article_id, l.to_article_id, l.relation, l.status, l.label,
                       l.curation_job_id, l.created_at,
                       p.id AS peer_id, p.slug AS peer_slug, p.title AS peer_title,
                       p.category AS peer_category, p.page_type AS peer_page_type, p.status AS peer_status
                  FROM knowledge_link l
                  JOIN knowledge_article p
                    ON p.tenant_id = l.tenant_id AND p.community_id = l.community_id
                   AND p.id = l.from_article_id
                 WHERE l.tenant_id = ? AND l.community_id = ? AND l.to_article_id = ?
                 ORDER BY l.status, l.relation, p.title, l.id
                """, (rs, rowNum) -> mapWithPeer(rs), tenantId, communityId, articleId);
    }

    public Optional<LinkRow> findById(UUID tenantId, UUID communityId, UUID linkId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT id, from_article_id, to_article_id, relation, status, label,
                       curation_job_id, created_at
                  FROM knowledge_link
                 WHERE tenant_id = ? AND community_id = ? AND id = ?
                """, (rs, rowNum) -> mapRow(rs), tenantId, communityId, linkId).stream().findFirst();
    }

    public Optional<LinkRow> findByKey(UUID tenantId, UUID communityId,
                                       UUID fromArticleId, UUID toArticleId, String relation) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT id, from_article_id, to_article_id, relation, status, label,
                       curation_job_id, created_at
                  FROM knowledge_link
                 WHERE tenant_id = ? AND community_id = ?
                   AND from_article_id = ? AND to_article_id = ? AND relation = ?
                """, (rs, rowNum) -> mapRow(rs), tenantId, communityId,
                fromArticleId, toArticleId, relation).stream().findFirst();
    }

    public UUID insertActive(UUID tenantId, UUID communityId, UUID fromArticleId, UUID toArticleId,
                             String relation, String label) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO knowledge_link
                    (id, tenant_id, community_id, from_article_id, to_article_id, relation,
                     status, curation_job_id, label)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', NULL, ?)
                """, id, tenantId, communityId, fromArticleId, toArticleId, relation, label);
        return id;
    }

    /** 手动重建命中旧 REJECTED/PROPOSED 同键链接时翻回 ACTIVE。 */
    public int reactivateToActive(UUID tenantId, UUID communityId, UUID linkId, String label) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_link
                   SET status = 'ACTIVE', label = ?, updated_at = now()
                 WHERE tenant_id = ? AND community_id = ? AND id = ?
                """, label, tenantId, communityId, linkId);
    }

    public int updateStatusFromProposed(UUID tenantId, UUID communityId, UUID linkId, String status) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_link
                   SET status = ?, updated_at = now()
                 WHERE tenant_id = ? AND community_id = ? AND id = ? AND status = 'PROPOSED'
                """, status, tenantId, communityId, linkId);
    }

    public int deleteActiveById(UUID tenantId, UUID communityId, UUID linkId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                DELETE FROM knowledge_link
                 WHERE tenant_id = ? AND community_id = ? AND id = ? AND status = 'ACTIVE'
                """, tenantId, communityId, linkId);
    }

    /** 串行化单小区内有向关系防环写入（事务提交时自动释放）。 */
    public void lockCommunityLinks(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text), 3))",
                statement -> statement.setString(1, tenantId + ":" + communityId),
                resultSet -> {
                });
    }

    /** 当前小区内某有向关系（SUPERSEDES / PREREQUISITE）全部 ACTIVE 边，供防环检测。 */
    public List<DirectedEdge> listActiveDirectedEdges(UUID tenantId, UUID communityId, String relation) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT from_article_id, to_article_id
                  FROM knowledge_link
                 WHERE tenant_id = ? AND community_id = ?
                   AND relation = ? AND status = 'ACTIVE'
                """, (rs, rowNum) -> new DirectedEdge(
                rs.getObject("from_article_id", UUID.class),
                rs.getObject("to_article_id", UUID.class)), tenantId, communityId, relation);
    }

    private static LinkRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LinkRow(
                rs.getObject("id", UUID.class),
                rs.getObject("from_article_id", UUID.class),
                rs.getObject("to_article_id", UUID.class),
                rs.getString("relation"),
                rs.getString("status"),
                rs.getString("label"),
                rs.getObject("curation_job_id", UUID.class),
                instant(rs.getTimestamp("created_at")));
    }

    private static LinkWithPeerRow mapWithPeer(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LinkWithPeerRow(
                rs.getObject("id", UUID.class),
                rs.getObject("from_article_id", UUID.class),
                rs.getObject("to_article_id", UUID.class),
                rs.getString("relation"),
                rs.getString("status"),
                rs.getString("label"),
                rs.getObject("curation_job_id", UUID.class),
                instant(rs.getTimestamp("created_at")),
                rs.getObject("peer_id", UUID.class),
                rs.getString("peer_slug"),
                rs.getString("peer_title"),
                rs.getString("peer_category"),
                rs.getString("peer_page_type"),
                rs.getString("peer_status"));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
