package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 新建知识页的修订版初始化（P018）。
 *
 * <p>知识页行插入后，在同一事务内生成 {@code version_no = 1} 的草稿修订版、
 * 确定性章节与默认受众（未指定时 {@code STAFF + allowedRoles = null}，仅
 * ROLE-001 可见）。手工新建、文档导入与后续策展提案共用同一初始化规则。</p>
 */
@Component
public class KnowledgePageBootstrapService {

    private final KnowledgeRevisionRepository revisions;
    private final KnowledgeAudienceRepository audiences;
    private final SectionSplitterService splitter;

    public KnowledgePageBootstrapService(KnowledgeRevisionRepository revisions,
                                  KnowledgeAudienceRepository audiences,
                                  SectionSplitterService splitter) {
        this.revisions = revisions;
        this.audiences = audiences;
        this.splitter = splitter;
    }

    /**
     * 为新建知识页生成第一版草稿修订版、章节与受众。
     *
     * @param article    已插入的知识页行
     * @param summary    初始摘要（可空）
     * @param aliases    别名（可空）
     * @param rules      受众规则；为空时默认 {@code STAFF + null}
     * @param sourceKind 修订版来源（MANUAL/IMPORT）
     * @param operatorId 操作人
     */
    public KnowledgeRevision initializeDraft(KnowledgeArticle article, String summary,
                                             List<String> aliases, List<KnowledgeAudienceRule> rules,
                                             String sourceKind, UUID operatorId) {
        return initializeDraft(article, summary, aliases, rules, sourceKind, operatorId, null);
    }

    public KnowledgeRevision initializeDraft(KnowledgeArticle article, String summary,
                                             List<String> aliases, List<KnowledgeAudienceRule> rules,
                                             String sourceKind, UUID operatorId, UUID sourceGapId) {
        String content = article.getContent();
        SectionSplitterService.SplitResult split = splitter.split(content);
        Instant now = Instant.now();
        KnowledgeRevision revision = new KnowledgeRevision(UUID.randomUUID(),
                article.getTenantId(), article.getCommunityId(), article.getId(), 1,
                article.getTitle(), summary, aliases == null ? List.of() : aliases,
                article.getCategory(), content, split.h2Headings(),
                SectionSplitterService.sha256Hex(content), KnowledgeRevision.STATUS_DRAFT, sourceKind,
                null, null, sourceGapId, null, null, null, null, null, operatorId, now, now);
        revisions.insertVersion(revision);
        revisions.insertSections(article.getTenantId(), article.getCommunityId(),
                revision.id(), split.sections());
        List<KnowledgeAudienceRule> effectiveRules = rules == null || rules.isEmpty()
                ? List.of(new KnowledgeAudienceRule(KnowledgeAudienceRule.STAFF, null))
                : rules;
        audiences.replace(article.getTenantId(), article.getCommunityId(), article.getId(),
                effectiveRules);
        return revision;
    }
}
