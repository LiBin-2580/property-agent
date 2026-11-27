package com.propertyagent.server.knowledge.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 原地微调待审修订版请求（契约 KnowledgeWorkingRevisionEditRequest，P018）。
 *
 * <p>仅 ROLE-001 可调用；保留 {@code IN_REVIEW} 与 {@code source_kind}，
 * 服务端重跑确定性切分、引用落地核验与 PII/动态事实扫描。{@code citations}
 * 为可选整体替换：提供时只允许修改既有引用的 quote/locator，未列出的引用删除；
 * 不提供时保持既有引用不变。</p>
 */
public record KnowledgeWorkingRevisionEditRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 300) String summary,
        List<@Size(max = 100) String> aliases,
        @Size(max = 64) String category,
        @NotBlank String contentMd,
        List<@Valid KnowledgeCitationEditRequest> citations) {
}
