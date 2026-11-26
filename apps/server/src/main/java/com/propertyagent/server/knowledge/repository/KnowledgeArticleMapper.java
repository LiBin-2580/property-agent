package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * 知识库条目 Mapper（FR-CS-001）。
 *
 * <p>管理列表查询（P016-B04 11.b，FR-CS-012/BR-035）使用显式参数化 SQL：keyword
 * 以转义后的 pattern 绑定参数传入并显式 {@code ESCAPE '\'}，count/page 共用同一
 * WHERE 谓词构造；查询形状冻结于 {@code evidence/P016-B04-11b-m0-technical-evidence.md} §2。
 * 不含 Agent 检索路径（searchPublished 仍走 BaseMapper/Wrapper，语义不变）。</p>
 */
@Mapper
public interface KnowledgeArticleMapper extends BaseMapper<KnowledgeArticle> {

    String COMPARISON_FILTER = """
            FROM knowledge_article
            WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND status = 'PUBLISHED'
            <if test="pattern != null">AND title ILIKE #{pattern} ESCAPE '\\'</if>
            """;

    @Select("<script> SELECT id, title, category, version, published_at " + COMPARISON_FILTER
            + " ORDER BY published_at DESC NULLS LAST, id ASC LIMIT #{limit} OFFSET #{offset} </script>")
    List<KnowledgeArticle> comparisonOptions(@Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
                                            @Param("pattern") String pattern, @Param("offset") long offset,
                                            @Param("limit") int limit);

    @Select("<script> SELECT count(*) " + COMPARISON_FILTER + " </script>")
    long countComparisonOptions(@Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
                                @Param("pattern") String pattern);

    @Select("SELECT EXISTS (SELECT 1 FROM knowledge_article WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND category = #{category})")
    boolean categoryExists(@Param("tenantId") UUID tenantId,
                           @Param("communityId") UUID communityId,
                           @Param("category") String category);

    /**
     * 管理列表 count（共谓词；status 缺省为 DRAFT/PUBLISHED，category 缺省不过滤，
     * keywordPattern 缺省不做子串过滤；显式双域条件与 FORCE RLS 双重防护）。
     */
    @Select("""
            <script>
            SELECT count(*)
            FROM knowledge_article
            WHERE tenant_id = #{tenantId}
              AND community_id = #{communityId}
              <choose>
                <when test="status != null">AND status = #{status}</when>
                <otherwise>AND status IN ('DRAFT', 'PUBLISHED')</otherwise>
              </choose>
              <if test="category != null">AND category = #{category}</if>
              <if test="keywordPattern != null">
                AND (title ILIKE #{keywordPattern} ESCAPE '\\'
                  OR content ILIKE #{keywordPattern} ESCAPE '\\')
              </if>
            </script>
            """)
    long countManaged(@Param("tenantId") UUID tenantId,
                      @Param("communityId") UUID communityId,
                      @Param("status") String status,
                      @Param("keywordPattern") String keywordPattern,
                      @Param("category") String category);

    /**
     * 管理列表分页（与 countManaged 共谓词；稳定排序 updated_at DESC, id ASC；
     * LIMIT/OFFSET 绑定参数）。
     */
    @Select("""
            <script>
            SELECT id, tenant_id, community_id, title, content, category, status, version,
                   published_at, published_by, created_by, created_at, updated_by, updated_at
            FROM knowledge_article
            WHERE tenant_id = #{tenantId}
              AND community_id = #{communityId}
              <choose>
                <when test="status != null">AND status = #{status}</when>
                <otherwise>AND status IN ('DRAFT', 'PUBLISHED')</otherwise>
              </choose>
              <if test="category != null">AND category = #{category}</if>
              <if test="keywordPattern != null">
                AND (title ILIKE #{keywordPattern} ESCAPE '\\'
                  OR content ILIKE #{keywordPattern} ESCAPE '\\')
              </if>
            ORDER BY updated_at DESC, id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<KnowledgeArticle> selectManagedPage(@Param("tenantId") UUID tenantId,
                                             @Param("communityId") UUID communityId,
                                             @Param("status") String status,
                                             @Param("keywordPattern") String keywordPattern,
                                             @Param("category") String category,
                                             @Param("offset") long offset,
                                             @Param("limit") int limit);
}
