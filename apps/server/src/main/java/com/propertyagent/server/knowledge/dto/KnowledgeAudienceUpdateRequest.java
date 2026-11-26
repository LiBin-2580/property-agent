package com.propertyagent.server.knowledge.dto;

import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 更新知识页受众请求（契约 KnowledgeAudienceUpdateRequest，P018）。
 *
 * <p>向 {@code OWNER} 开放或放宽 {@code STAFF.allowedRoles} 必须携带
 * {@code confirmOwnerExposure=true}，否则 409 拒绝；成功时强制写入含
 * {@code before/after} 差量的 {@code AuditEvent}（I9）。</p>
 */
public record KnowledgeAudienceUpdateRequest(
        @NotEmpty List<KnowledgeAudienceRule> audiences,
        Boolean confirmOwnerExposure) {

    public boolean ownerExposureConfirmed() {
        return Boolean.TRUE.equals(confirmOwnerExposure);
    }
}
