package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 知识页受众与角色白名单仓库（P018，knowledge 模块内部使用）。 */
public interface KnowledgeAudienceRepository {

    List<KnowledgeAudienceRule> list(UUID tenantId, UUID communityId, UUID articleId);

    /** 批量读取，供列表响应装配受众展示（避免逐页查询）。 */
    Map<UUID, List<KnowledgeAudienceRule>> listByArticleIds(
            UUID tenantId, UUID communityId, Collection<UUID> articleIds);

    /** 原子替换某页受众集合（已存在行先删后插）。 */
    void replace(UUID tenantId, UUID communityId, UUID articleId,
                 List<KnowledgeAudienceRule> rules);

    boolean hasAudience(UUID tenantId, UUID communityId, UUID articleId, String audience);
}
