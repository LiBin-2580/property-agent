package com.propertyagent.server.knowledge.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 新建知识页请求（契约 KnowledgeArticleCreateRequest，P018 扩展）。
 *
 * <p>{@code slug/pageType/summary/aliases/audiences} 可选；未指定受众时默认
 * {@code STAFF + allowedRoles=null}（仅 ROLE-001 可见），绝不默认暴露给业主。</p>
 */
public record KnowledgeArticleCreateRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        @Size(max = 64) String category,
        @Size(max = 128) String slug,
        @Pattern(regexp = "FAQ|POLICY|SOP|TROUBLESHOOTING|GLOSSARY",
                message = "知识页类型无效") String pageType,
        @Size(max = 300) String summary,
        List<@Size(max = 100) String> aliases,
        List<@Valid KnowledgeAudienceRuleRequest> audiences,
        Boolean confirmOwnerExposure) {

    public boolean ownerExposureConfirmed() {
        return Boolean.TRUE.equals(confirmOwnerExposure);
    }
}
