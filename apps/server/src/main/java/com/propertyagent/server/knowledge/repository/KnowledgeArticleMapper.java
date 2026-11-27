package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

/**
 * 知识页 Mapper（FR-CS-001 / P018）。
 *
 * <p>管理列表查询（P016-B04 11.b，FR-CS-012/BR-035）使用显式参数化 SQL：keyword
 * 以转义后的 pattern 绑定参数传入并显式 {@code ESCAPE '\'}，count/page 共用同一
 * WHERE 谓词构造；查询形状冻结于 {@code evidence/P016-B04-11b-m0-technical-evidence.md} §2。</p>
 *
 * <p>P018 追加：按库内活角色收窄的受众可见性谓词（{@link #VISIBILITY_FILTER}）、
 * 受众/页面类型筛选、发布/停用/投影同步的显式 UPDATE（避免 MyBatis-Plus
 * {@code @Version} 对工作草稿的无意递增，I8）。</p>
 */
@Mapper
public interface KnowledgeArticleMapper extends BaseMapper<KnowledgeArticle> {

    String COLUMNS = """
            id, tenant_id, community_id, slug, page_type, owner_id, review_due_at,
            published_version_id, title, content, category, status, version,
            published_at, published_by, created_by, created_at, updated_by, updated_at
            """;

    /**
     * 管理端读隔离谓词（P018 §5.1）：调用方为 ROLE-001 时不设置
     * {@code visibilityAudiencesCsv}（不受限）；否则要求存在满足以下条件的受众行：
     * 受众在允许集合内，且 STAFF 受众命中活角色白名单，或白名单为空时调用方持有 ROLE-001。
     *
     * <p>角色/受众以 CSV 传入后经 {@code string_to_array} 转 text[]；调用方保证不含逗号。</p>
     */
    String VISIBILITY_FILTER = """
            <if test="visibilityAudiencesCsv != null">
              AND EXISTS (
                  SELECT 1 FROM knowledge_article_audience aud
                   WHERE aud.tenant_id = a.tenant_id
                     AND aud.community_id = a.community_id
                     AND aud.article_id = a.id
                     AND aud.audience = ANY(string_to_array(#{visibilityAudiencesCsv}, ','))
                     AND (aud.audience &lt;&gt; 'STAFF'
                          -- ROLE-001 是唯一经理角色：可见本小区全部内部受众，
                          -- 不受 STAFF.allowed_roles 限制（P018 §5.1）。
                          OR 'ROLE-001' = ANY(string_to_array(#{visibilityRolesCsv}, ','))
                          OR (aud.allowed_roles IS NOT NULL
                              AND cardinality(aud.allowed_roles) &gt; 0
                              AND aud.allowed_roles &amp;&amp; string_to_array(#{visibilityRolesCsv}, ','))))
            </if>
            """;

    String COMPARISON_FILTER = """
            FROM knowledge_article a
            WHERE a.tenant_id = #{tenantId} AND a.community_id = #{communityId}
              AND a.status = 'PUBLISHED'
            <if test="pattern != null">AND a.title ILIKE #{pattern} ESCAPE '\\'</if>
            """ + VISIBILITY_FILTER;

    @Select("<script> SELECT a.id, a.title, a.category, a.version, a.published_at " + COMPARISON_FILTER
            + " ORDER BY a.published_at DESC NULLS LAST, a.id ASC LIMIT #{limit} OFFSET #{offset} </script>")
    List<KnowledgeArticle> comparisonOptions(
            @Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
            @Param("pattern") String pattern,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv,
            @Param("offset") long offset, @Param("limit") int limit);

    @Select("<script> SELECT count(*) " + COMPARISON_FILTER + " </script>")
    long countComparisonOptions(
            @Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
            @Param("pattern") String pattern,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv);

    @Select("SELECT EXISTS (SELECT 1 FROM knowledge_article WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND category = #{category})")
    boolean categoryExists(@Param("tenantId") UUID tenantId,
                           @Param("communityId") UUID communityId,
                           @Param("category") String category);

    @Select("SELECT " + COLUMNS + " FROM knowledge_article"
            + " WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND slug = #{slug}")
    KnowledgeArticle findBySlug(@Param("tenantId") UUID tenantId,
                                @Param("communityId") UUID communityId,
                                @Param("slug") String slug);

    /** 双域内按主键读取知识页（RLS 之外的双保险）。 */
    @Select("SELECT " + COLUMNS + " FROM knowledge_article"
            + " WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}")
    KnowledgeArticle findInScope(@Param("tenantId") UUID tenantId,
                                 @Param("communityId") UUID communityId,
                                 @Param("articleId") UUID articleId);

    /** I5/I6 发布/停用事务的知识页行锁。 */
    @Select("SELECT " + COLUMNS + " FROM knowledge_article"
            + " WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}"
            + " FOR UPDATE")
    KnowledgeArticle lockInScope(@Param("tenantId") UUID tenantId,
                                 @Param("communityId") UUID communityId,
                                 @Param("articleId") UUID articleId);

    /**
     * 管理列表 count（共谓词；status 缺省为 DRAFT/PUBLISHED，category/audience/pageType
     * 缺省不过滤，keywordPattern 缺省不做子串过滤；显式双域条件与 FORCE RLS 双重防护）。
     */
    @Select("""
            <script>
            SELECT count(*)
            FROM knowledge_article a
            WHERE a.tenant_id = #{tenantId}
              AND a.community_id = #{communityId}
              <choose>
                <when test="status != null">AND a.status = #{status}</when>
                <otherwise>AND a.status IN ('DRAFT', 'PUBLISHED')</otherwise>
              </choose>
              <if test="category != null">AND a.category = #{category}</if>
              <if test="pageType != null">AND a.page_type = #{pageType}</if>
              <if test="revisionStatus != null">
                <choose>
                  <when test="revisionStatus == 'PUBLISHED'">
                    AND a.status = 'PUBLISHED'
                    AND NOT EXISTS (SELECT 1 FROM knowledge_article_version w
                                     WHERE w.tenant_id = a.tenant_id
                                       AND w.community_id = a.community_id
                                       AND w.article_id = a.id
                                       AND w.status IN ('DRAFT', 'IN_REVIEW'))
                  </when>
                  <otherwise>
                    AND EXISTS (SELECT 1 FROM knowledge_article_version w
                                 WHERE w.tenant_id = a.tenant_id
                                   AND w.community_id = a.community_id
                                   AND w.article_id = a.id
                                   AND w.status = #{revisionStatus})
                  </otherwise>
                </choose>
              </if>
              <if test="keywordPattern != null">
                AND (a.title ILIKE #{keywordPattern} ESCAPE '\\'
                  OR a.content ILIKE #{keywordPattern} ESCAPE '\\')
              </if>
              <if test="audience != null">
                AND EXISTS (SELECT 1 FROM knowledge_article_audience f
                             WHERE f.tenant_id = a.tenant_id AND f.community_id = a.community_id
                               AND f.article_id = a.id AND f.audience = #{audience})
              </if>
            """ + VISIBILITY_FILTER + """
            </script>
            """)
    long countManaged(@Param("tenantId") UUID tenantId,
                      @Param("communityId") UUID communityId,
                      @Param("status") String status,
                      @Param("keywordPattern") String keywordPattern,
                      @Param("category") String category,
                      @Param("audience") String audience,
                      @Param("pageType") String pageType,
                      @Param("revisionStatus") String revisionStatus,
                      @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
                      @Param("visibilityRolesCsv") String visibilityRolesCsv);

    /**
     * 管理列表分页（与 countManaged 共谓词；稳定排序 updated_at DESC, id ASC；
     * LIMIT/OFFSET 绑定参数）。
     */
    @Select("""
            <script>
            SELECT a.id, a.tenant_id, a.community_id, a.slug, a.page_type, a.owner_id,
                   a.review_due_at, a.published_version_id, a.title, a.content, a.category,
                   a.status, a.version, a.published_at, a.published_by, a.created_by,
                   a.created_at, a.updated_by, a.updated_at
            FROM knowledge_article a
            WHERE a.tenant_id = #{tenantId}
              AND a.community_id = #{communityId}
              <choose>
                <when test="status != null">AND a.status = #{status}</when>
                <otherwise>AND a.status IN ('DRAFT', 'PUBLISHED')</otherwise>
              </choose>
              <if test="category != null">AND a.category = #{category}</if>
              <if test="pageType != null">AND a.page_type = #{pageType}</if>
              <if test="revisionStatus != null">
                <choose>
                  <when test="revisionStatus == 'PUBLISHED'">
                    AND a.status = 'PUBLISHED'
                    AND NOT EXISTS (SELECT 1 FROM knowledge_article_version w
                                     WHERE w.tenant_id = a.tenant_id
                                       AND w.community_id = a.community_id
                                       AND w.article_id = a.id
                                       AND w.status IN ('DRAFT', 'IN_REVIEW'))
                  </when>
                  <otherwise>
                    AND EXISTS (SELECT 1 FROM knowledge_article_version w
                                 WHERE w.tenant_id = a.tenant_id
                                   AND w.community_id = a.community_id
                                   AND w.article_id = a.id
                                   AND w.status = #{revisionStatus})
                  </otherwise>
                </choose>
              </if>
              <if test="keywordPattern != null">
                AND (a.title ILIKE #{keywordPattern} ESCAPE '\\'
                  OR a.content ILIKE #{keywordPattern} ESCAPE '\\')
              </if>
              <if test="audience != null">
                AND EXISTS (SELECT 1 FROM knowledge_article_audience f
                             WHERE f.tenant_id = a.tenant_id AND f.community_id = a.community_id
                               AND f.article_id = a.id AND f.audience = #{audience})
              </if>
            """ + VISIBILITY_FILTER + """
            ORDER BY a.updated_at DESC, a.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<KnowledgeArticle> selectManagedPage(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("status") String status,
            @Param("keywordPattern") String keywordPattern,
            @Param("category") String category,
            @Param("audience") String audience,
            @Param("pageType") String pageType,
            @Param("revisionStatus") String revisionStatus,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /**
     * 轻量 Wiki 页面树查询（P018 Phase 2，不含 content 正文；共谓词 + 稳定分类/标题排序）。
     */
    @Select("""
            <script>
            SELECT a.id, a.tenant_id, a.community_id, a.slug, a.page_type, a.owner_id,
                   a.review_due_at, a.published_version_id, a.title, '' AS content, a.category,
                   a.status, a.version, a.published_at, a.published_by, a.created_by,
                   a.created_at, a.updated_by, a.updated_at
            FROM knowledge_article a
            WHERE a.tenant_id = #{tenantId}
              AND a.community_id = #{communityId}
              <choose>
                <when test="status != null">AND a.status = #{status}</when>
                <otherwise>AND a.status IN ('DRAFT', 'PUBLISHED')</otherwise>
              </choose>
              <if test="category != null">AND a.category = #{category}</if>
              <if test="pageType != null">AND a.page_type = #{pageType}</if>
              <if test="revisionStatus != null">
                <choose>
                  <when test="revisionStatus == 'PUBLISHED'">
                    AND a.status = 'PUBLISHED'
                    AND NOT EXISTS (SELECT 1 FROM knowledge_article_version w
                                     WHERE w.tenant_id = a.tenant_id
                                       AND w.community_id = a.community_id
                                       AND w.article_id = a.id
                                       AND w.status IN ('DRAFT', 'IN_REVIEW'))
                  </when>
                  <otherwise>
                    AND EXISTS (SELECT 1 FROM knowledge_article_version w
                                 WHERE w.tenant_id = a.tenant_id
                                   AND w.community_id = a.community_id
                                   AND w.article_id = a.id
                                   AND w.status = #{revisionStatus})
                  </otherwise>
                </choose>
              </if>
              <if test="keywordPattern != null">
                AND (a.title ILIKE #{keywordPattern} ESCAPE '\\'
                  OR a.content ILIKE #{keywordPattern} ESCAPE '\\')
              </if>
              <if test="audience != null">
                AND EXISTS (SELECT 1 FROM knowledge_article_audience f
                             WHERE f.tenant_id = a.tenant_id AND f.community_id = a.community_id
                               AND f.article_id = a.id AND f.audience = #{audience})
              </if>
            """ + VISIBILITY_FILTER + """
            ORDER BY a.category NULLS LAST, a.title ASC, a.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<KnowledgeArticle> selectTreeNodes(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("status") String status,
            @Param("keywordPattern") String keywordPattern,
            @Param("category") String category,
            @Param("audience") String audience,
            @Param("pageType") String pageType,
            @Param("revisionStatus") String revisionStatus,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv,
            @Param("limit") int limit);

    /** 仅刷新页面元数据时间戳（受众变更等），不改变内容与 Lock Version。 */
    @Update("""
            UPDATE knowledge_article
               SET updated_by = #{updatedBy}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}
            """)
    int touchMetadata(@Param("tenantId") UUID tenantId,
                      @Param("communityId") UUID communityId,
                      @Param("articleId") UUID articleId,
                      @Param("updatedBy") UUID updatedBy);

    /**
     * 页面元数据（页面类型）变更；与内容编辑分离。
     *
     * <p>P018：路由元数据不改变对外发布内容，也不参与制度对照的来源一致性校验，
     * 因此不递增 Lock Version（I8/§4.2 第 2 行：编辑已发布页不递增乐观锁版本）。</p>
     */
    @Update("""
            UPDATE knowledge_article
               SET page_type = #{pageType}, updated_by = #{updatedBy}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}
            """)
    int updatePageType(@Param("tenantId") UUID tenantId,
                       @Param("communityId") UUID communityId,
                       @Param("articleId") UUID articleId,
                       @Param("pageType") String pageType,
                       @Param("updatedBy") UUID updatedBy);

    /**
     * 纯草稿页编辑：投影列与草稿修订版同步（I8 允许草稿页投影随草稿变化）。
     * 已发布页编辑不调用本语句（投影继续服务旧 PUBLISHED 修订版）。
     */
    @Update("""
            UPDATE knowledge_article
               SET title = #{title}, content = #{content}, category = #{category},
                   updated_by = #{updatedBy}, updated_at = now(), version = version + 1
             WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}
            """)
    int updateDraftProjection(@Param("tenantId") UUID tenantId,
                              @Param("communityId") UUID communityId,
                              @Param("articleId") UUID articleId,
                              @Param("title") String title,
                              @Param("content") String content,
                              @Param("category") String category,
                              @Param("updatedBy") UUID updatedBy);

    /** I5：发布事务最后一页更新（status/published_version_id/投影列同语句满足 I3）。 */
    @Update("""
            UPDATE knowledge_article
               SET status = 'PUBLISHED',
                   published_version_id = #{versionId},
                   title = #{title}, content = #{content}, category = #{category},
                   page_type = coalesce(#{pageType}, page_type),
                   published_at = now(), published_by = #{publishedBy},
                   updated_by = #{publishedBy}, updated_at = now(),
                   version = version + 1
             WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}
            """)
    int markPublished(@Param("tenantId") UUID tenantId,
                      @Param("communityId") UUID communityId,
                      @Param("articleId") UUID articleId,
                      @Param("versionId") UUID versionId,
                      @Param("title") String title,
                      @Param("content") String content,
                      @Param("category") String category,
                      @Param("pageType") String pageType,
                      @Param("publishedBy") UUID publishedBy);

    /** I6：停用同语句清空 published_version_id 并置 DISABLED（满足 I3）。 */
    @Update("""
            UPDATE knowledge_article
               SET status = 'DISABLED', published_version_id = NULL,
                   updated_by = #{updatedBy}, updated_at = now(), version = version + 1
             WHERE tenant_id = #{tenantId} AND community_id = #{communityId} AND id = #{articleId}
            """)
    int markDisabled(@Param("tenantId") UUID tenantId,
                     @Param("communityId") UUID communityId,
                     @Param("articleId") UUID articleId,
                     @Param("updatedBy") UUID updatedBy);

    /** Agent 关键词检索（P018：强制 WikiScope 受众裁剪，报文字面 LIKE）。 */
    @Select("""
            <script>
            SELECT a.id, a.tenant_id, a.community_id, a.slug, a.page_type, a.published_version_id,
                   a.title, a.content, a.category, a.status, a.version, a.published_at, a.updated_at
              FROM knowledge_article a
             WHERE a.tenant_id = #{tenantId} AND a.community_id = #{communityId}
               AND a.status = 'PUBLISHED'
               AND (a.title ILIKE #{pattern} ESCAPE '\\' OR a.content ILIKE #{pattern} ESCAPE '\\')
            """ + VISIBILITY_FILTER + """
             ORDER BY a.updated_at DESC, a.id ASC
             LIMIT #{limit}
            </script>
            """)
    List<KnowledgeArticle> searchPublishedScoped(
            @Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
            @Param("pattern") String pattern,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv,
            @Param("limit") int limit);

    /** Agent 自然语言回退候选（有界正文长度 + 受众裁剪）。 */
    @Select("""
            <script>
            SELECT a.id, a.tenant_id, a.community_id, a.slug, a.page_type,
                   a.title, LEFT(a.content, #{contentLength}) AS content, a.category,
                   a.status, a.updated_at
              FROM knowledge_article a
             WHERE a.tenant_id = #{tenantId} AND a.community_id = #{communityId}
               AND a.status = 'PUBLISHED'
            """ + VISIBILITY_FILTER + """
             ORDER BY a.updated_at DESC, a.id ASC
             LIMIT #{limit}
            </script>
            """)
    List<KnowledgeArticle> searchCandidatesScoped(
            @Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
            @Param("contentLength") int contentLength,
            @Param("visibilityAudiencesCsv") String visibilityAudiencesCsv,
            @Param("visibilityRolesCsv") String visibilityRolesCsv,
            @Param("limit") int limit);
}
