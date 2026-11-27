package com.propertyagent.server.knowledge.support;

import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * P018 Wiki 集成测试夹具（Ticket 02）。
 *
 * <p>业务表启用 FORCE RLS，夹具统一由容器超级用户写入；页面先以 {@code DRAFT} 插入，
 * 再切到目标状态，满足 I3「{@code PUBLISHED} 必持有 {@code published_version_id}」。</p>
 */
public final class KnowledgeWikiFixtures {

    private KnowledgeWikiFixtures() {
    }

    /** 已发布的测试页与章节。 */
    public record SeededPage(UUID articleId, UUID versionId, List<SeededSection> sections) {
    }

    /** 章节夹具。 */
    public record SeededSection(UUID sectionId, String anchor, String heading, String content) {
    }

    /** 写入一页 {@code PUBLISHED} 知识页（受众 OWNER），章节按传入顺序编号。 */
    public static SeededPage seedOwnerPage(JdbcTemplate seed, UUID tenant, UUID community,
                                           String slug, String title, String category,
                                           String summary, List<String> aliases,
                                           String headingsJson, String... sectionContents) {
        return seedPage(seed, tenant, community, slug, title, "OWNER", null, category, summary,
                aliases, headingsJson, sectionContents);
    }

    /** 写入一页 {@code PUBLISHED} 知识页与受众/角色限制。 */
    public static SeededPage seedPage(JdbcTemplate seed, UUID tenant, UUID community,
                                      String slug, String title, String audience, String allowedRole,
                                      String category, String summary, List<String> aliases,
                                      String headingsJson, String... sectionContents) {
        return seedPage(seed, tenant, community, slug, title, "PUBLISHED", "PUBLISHED",
                audience, allowedRole, category, summary, aliases, headingsJson, sectionContents);
    }

    /** 写入一页知识页与一个修订版（可指定页面/修订版状态）。 */
    public static SeededPage seedPage(JdbcTemplate seed, UUID tenant, UUID community,
                                      String slug, String title, String articleStatus,
                                      String revisionStatus, String audience, String allowedRole,
                                      String category, String summary, List<String> aliases,
                                      String headingsJson, String... sectionContents) {
        UUID articleId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        String content = String.join("\n\n", sectionContents);
        seed.update("""
                INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content,
                    category, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', 1, NOW(), NOW())
                """, articleId, tenant, community, slug, title, content, category);
        seed.update("""
                INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id,
                    version_no, title, summary, aliases, category, content_md, headings_json,
                    content_hash, status, source_kind)
                VALUES (?, ?, ?, ?, 1, ?, ?, ?::text[], ?, ?, ?::jsonb, ?, ?, 'MANUAL')
                """, versionId, tenant, community, articleId, title, summary,
                aliases == null ? "{}" : toArrayLiteral(aliases), category, content,
                headingsJson == null ? "[]" : headingsJson, hash(content), revisionStatus);
        seed.update("""
                INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id,
                    audience, allowed_roles)
                VALUES (?, ?, ?, ?, ?::text[])
                """, tenant, community, articleId, audience,
                allowedRole == null ? null : "{" + allowedRole + "}");
        List<SeededSection> sections = new ArrayList<>();
        for (int index = 0; index < sectionContents.length; index++) {
            UUID sectionId = UUID.randomUUID();
            String anchor = "sec-" + (index + 1);
            String heading = "章节" + (index + 1);
            String sectionContent = sectionContents[index];
            seed.update("""
                    INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                        heading, heading_path, anchor, content, char_count, content_hash, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?, NOW())
                    """, sectionId, tenant, community, versionId, index + 1, heading,
                    "{" + heading + "}", anchor, sectionContent, sectionContent.length(),
                    hash(sectionContent));
            sections.add(new SeededSection(sectionId, anchor, heading, sectionContent));
        }
        if ("PUBLISHED".equals(articleStatus)) {
            seed.update("""
                    UPDATE knowledge_article
                       SET status = 'PUBLISHED', published_version_id = ?, published_at = NOW()
                     WHERE tenant_id = ? AND community_id = ? AND id = ?
                    """, versionId, tenant, community, articleId);
        } else {
            seed.update("""
                    UPDATE knowledge_article SET status = ?
                     WHERE tenant_id = ? AND community_id = ? AND id = ?
                    """, articleStatus, tenant, community, articleId);
        }
        return new SeededPage(articleId, versionId, sections);
    }

    /** 写入知识页关系（SUPERSEDES：新页 from → 旧页 to；PREREQUISITE：当前页 from → 前置页 to）。 */
    public static void seedLink(JdbcTemplate seed, UUID tenant, UUID community,
                                UUID fromArticleId, UUID toArticleId, String relation, String status) {
        seed.update("""
                INSERT INTO knowledge_link (id, tenant_id, community_id, from_article_id,
                    to_article_id, relation, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """, UUID.randomUUID(), tenant, community, fromArticleId, toArticleId, relation, status);
    }

    /** 写入一条 QUEUED 的客服 Agent Run（payload 携带源对话与源消息）。 */
    public static UUID seedCustomerServiceRun(JdbcTemplate seed, UUID tenant, UUID community,
                                              UUID conversationId, UUID messageId) {
        UUID runId = UUID.randomUUID();
        String payload = "{\"conversationId\":\"" + conversationId + "\",\"messageId\":\""
                + messageId + "\",\"senderType\":\"OWNER\",\"channel\":\"OWNER_WEB\"}";
        seed.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,
                    status, payload_version, payload, registration_key)
                VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', 'QUEUED', 'agent-run-v1', ?::jsonb, ?)
                """, UUID.randomUUID(), tenant, community, runId, payload,
                "fixture:" + runId);
        return runId;
    }

    /** 十六进制 SHA-256（满足 {@code content_hash VARCHAR(64)}）。 */
    public static String hash(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String toArrayLiteral(List<String> values) {
        StringBuilder builder = new StringBuilder("{");
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append('"').append(values.get(index).replace("\"", "\\\"")).append('"');
        }
        return builder.append('}').toString();
    }
}
