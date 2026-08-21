package com.propertyagent.server.identity.api;

import java.util.List;
import java.util.UUID;

/**
 * 业主账号公开查询服务（Spring Modulith 命名空间暴露，P004-M3-2 假设 1）。
 *
 * <p>customerservice 关键词三段并集的姓名段经此接口查询（不直查 identity
 * 内部表，System Design §5.2 规则 1）；租户内查询，RLS 之外显式双保险。</p>
 */
public interface ConversationOwnerQueryService {

    /** 按联系人姓名关键词模糊匹配返回业主账号 ID（对话关键词姓名段）。 */
    List<UUID> findOwnerAccountIdsByContactNameKeyword(UUID tenantId, String keyword);
}