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
        activate(tenantId, communityId);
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

    private void activate(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                communityId.toString());
    }
}
