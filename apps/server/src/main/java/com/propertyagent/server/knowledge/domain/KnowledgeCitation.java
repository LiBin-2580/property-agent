package com.propertyagent.server.knowledge.domain;

import java.util.UUID;

/**
 * 来源引用（P018 §4.1，表 {@code knowledge_citation}）。
 *
 * <p>{@code sourceArchived} 不落库：读取时由 {@code knowledge_source_document.cleanup_status
 * = 'DELETED'} 派生（单一事实源）。</p>
 */
public record KnowledgeCitation(
        UUID id,
        UUID versionId,
        UUID sectionId,
        String sourceType,
        UUID sourceRefId,
        String sourceRefText,
        String locator,
        String quote,
        boolean verified,
        boolean sourceArchived) {

    public static final String SOURCE_IMPORT_DOCUMENT = "IMPORT_DOCUMENT";
    public static final String SOURCE_ARTICLE = "ARTICLE";
    public static final String SOURCE_POLICY_REF = "POLICY_REF";
    public static final String SOURCE_CONVERSATION_REDACTED = "CONVERSATION_REDACTED";
}
