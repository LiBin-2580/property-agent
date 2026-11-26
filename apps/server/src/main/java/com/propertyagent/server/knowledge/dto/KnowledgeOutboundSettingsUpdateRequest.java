package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 更新小区级知识外发开关（契约 KnowledgeOutboundSettingsUpdateRequest，P018）。
 *
 * <p>两项开关与 {@code version} 均为必填；缺失字段返回 400，不按 false 静默处理。</p>
 */
public record KnowledgeOutboundSettingsUpdateRequest(
        @NotNull Boolean curationOutboundEnabled,
        @NotNull Boolean internalWikiOutboundEnabled,
        @NotNull @PositiveOrZero Long version
) {
}
