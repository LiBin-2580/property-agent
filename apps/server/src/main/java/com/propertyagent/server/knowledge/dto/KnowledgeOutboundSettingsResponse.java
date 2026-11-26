package com.propertyagent.server.knowledge.dto;

import java.time.Instant;

/**
 * 小区级知识外发安全开关（契约 KnowledgeOutboundSettingsResponse，P018）。
 *
 * <p>默认均关闭；{@code version} 为乐观锁版本。</p>
 */
public record KnowledgeOutboundSettingsResponse(
        boolean curationOutboundEnabled,
        boolean internalWikiOutboundEnabled,
        long version,
        Instant updatedAt
) {
}
