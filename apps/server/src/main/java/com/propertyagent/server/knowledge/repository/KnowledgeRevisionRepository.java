package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.domain.KnowledgeRevisionSummary;
import com.propertyagent.server.knowledge.domain.KnowledgeSection;
import com.propertyagent.server.knowledge.domain.KnowledgeSectionDraft;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 内容修订版 / 章节 / 来源引用的读写仓库（P018，knowledge 模块内部使用）。
 *
 * <p>所有语句显式携带 {@code (tenant_id, community_id)} 双域条件（RLS 之外的双保险），
 * 工作草稿写入只落 {@code knowledge_article_version} 及其子表，绝不触碰
 * {@code knowledge_article.version}（I8）。</p>
 */
public interface KnowledgeRevisionRepository {

    /** 当前活跃工作修订版（DRAFT / IN_REVIEW），每页至多一条（I2）。 */
    Optional<KnowledgeRevision> findWorkingVersion(UUID tenantId, UUID communityId, UUID articleId);

    /** 页面 {@code published_version_id} 指向的已发布修订版。 */
    Optional<KnowledgeRevision> findPublishedVersion(UUID tenantId, UUID communityId, UUID articleId);

    /** 最近一个 SUPERSEDED 修订版（{@code DISABLED} 无草稿重发克隆源）。 */
    Optional<KnowledgeRevision> findLatestSuperseded(UUID tenantId, UUID communityId, UUID articleId);

    /** 该页全部内容修订版列表，按 {@code version_no DESC} 排序（仅 ROLE-001）。 */
    List<KnowledgeRevision> listRevisions(UUID tenantId, UUID communityId, UUID articleId);

    /** 按主键读取该页指定修订版（仅 ROLE-001）。 */
    Optional<KnowledgeRevision> findRevisionById(UUID tenantId, UUID communityId,
                                                 UUID articleId, UUID revisionId);

    int countVersions(UUID tenantId, UUID communityId, UUID articleId);

    int maxVersionNo(UUID tenantId, UUID communityId, UUID articleId);

    void insertVersion(KnowledgeRevision revision);

    /** 原地更新工作修订版内容（含标题/摘要/别名/分类/Markdown/标题索引/哈希）。 */
    void updateWorkingContent(KnowledgeRevision revision);

    /** 状态跃迁与审核/发布/退回元数据；I7 由数据库触发器兜底。 */
    void updateStatus(UUID tenantId, UUID communityId, UUID versionId, String status,
                      UUID reviewedBy, UUID publishedBy, String rejectReason);

    void deleteSections(UUID tenantId, UUID communityId, UUID versionId);

    void insertSections(UUID tenantId, UUID communityId, UUID versionId,
                        List<KnowledgeSectionDraft> sections);

    /** 批量写入来源引用（策展提案落库；section_id 由调用方决定，可空）。 */
    void insertCitations(UUID tenantId, UUID communityId, UUID versionId,
                         List<KnowledgeCitation> citations);

    List<KnowledgeSection> listSections(UUID tenantId, UUID communityId, UUID versionId);

    /** 复制章节到新修订版，返回 {@code anchor → 新章节 ID} 映射（重发克隆用）。 */
    Map<String, UUID> copySections(UUID tenantId, UUID communityId,
                                   UUID fromVersionId, UUID toVersionId);

    List<KnowledgeCitation> listCitations(UUID tenantId, UUID communityId, UUID versionId);

    void updateCitationVerified(UUID tenantId, UUID communityId, UUID citationId, boolean verified);

    /** 审核微调：仅改摘录/定位，来源类型与 sourceRefId 保持不变。 */
    int updateCitationContent(UUID tenantId, UUID communityId, UUID citationId,
                              String quote, String locator);

    /** 审核微调：删除无效引用。 */
    int deleteCitation(UUID tenantId, UUID communityId, UUID citationId);

    /** 复制来源引用到新修订版，并按 {@code anchor → 章节 ID} 重映射 section_id。 */
    void copyCitations(UUID tenantId, UUID communityId, UUID fromVersionId, UUID toVersionId,
                       Map<String, UUID> sectionIdByAnchor);

    /** 引用核验用来源正文：仅 IMPORT_DOCUMENT 且 {@code extracted_text} 未清理时返回。 */
    Optional<String> findSourceDocumentText(UUID tenantId, UUID communityId, UUID sourceDocumentId);

    /** 引用核验用 ARTICLE 来源正文（source_ref_id 视为被引修订版 ID）。 */
    Optional<String> findVersionContent(UUID tenantId, UUID communityId, UUID versionId);

    /** 批量读取当前已发布修订版与活跃工作修订版的摘要投影（列表装配用）。 */
    List<KnowledgeRevisionSummary> listRevisionSummaries(
            UUID tenantId, UUID communityId, Collection<UUID> articleIds);
}
