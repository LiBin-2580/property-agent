package com.propertyagent.server.knowledge.domain;

import java.util.List;
import java.util.UUID;

/**
 * 修订版列表投影（管理端列表装配用，避免逐页查询）。
 *
 * @param articleId 所属知识页
 * @param id        修订版 ID
 * @param versionNo 修订版序号
 * @param status    DRAFT/IN_REVIEW/PUBLISHED/SUPERSEDED/REJECTED
 * @param summary   摘要（可为空）
 * @param aliases   别名
 * @param published 是否为页面当前已发布修订版
 */
public record KnowledgeRevisionSummary(
        UUID articleId,
        UUID id,
        int versionNo,
        String status,
        String summary,
        List<String> aliases,
        boolean published) {
}
