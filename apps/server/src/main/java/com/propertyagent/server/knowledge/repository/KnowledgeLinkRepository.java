package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/** 知识页关系仓库（P018）：发布时把 {@code PROPOSED} 链接转正为 {@code ACTIVE}。 */
@Repository
public class KnowledgeLinkRepository {

    private final JdbcTemplate jdbc;

    public KnowledgeLinkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 发布事务内将对端已 PUBLISHED 的 {@code PROPOSED} 链接转 {@code ACTIVE}。
     *
     * @return 转正行数
     */
    public int activateProposedLinks(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_link l
                   SET status = 'ACTIVE', updated_at = now()
                 WHERE l.tenant_id = ? AND l.community_id = ?
                   AND l.status = 'PROPOSED'
                   AND (l.from_article_id = ? OR l.to_article_id = ?)
                   AND EXISTS (
                       SELECT 1 FROM knowledge_article peer
                        WHERE peer.tenant_id = l.tenant_id AND peer.community_id = l.community_id
                          AND peer.id = CASE WHEN l.from_article_id = ? THEN l.to_article_id
                                             ELSE l.from_article_id END
                          AND peer.status = 'PUBLISHED')
                """, tenantId, communityId, articleId, articleId, articleId);
    }

    /** 策展提案链接：落 {@code PROPOSED}，重复关系幂等跳过。 */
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

}
