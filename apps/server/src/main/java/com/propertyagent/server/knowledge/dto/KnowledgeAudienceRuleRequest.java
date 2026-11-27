package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.List;

/**
 * 知识页受众规则入参（P018 §4.1；契约 KnowledgeAudienceRule）。
 *
 * <p>仅 {@code STAFF} 可配置 {@code allowedRoles}；{@code null} 或空数组表示
 * 仅 ROLE-001（经理）可见。</p>
 */
public record KnowledgeAudienceRuleRequest(
        @NotBlank
        @Pattern(regexp = "OWNER|STAFF|REPAIR|COLLECTION",
                message = "受众必须是 OWNER/STAFF/REPAIR/COLLECTION")
        String audience,
        List<@Pattern(regexp = "ROLE-00[1-3]", message = "未知内部角色") String> allowedRoles) {
}
