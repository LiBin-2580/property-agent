package com.propertyagent.server.knowledge.application;

import java.util.List;
import java.util.UUID;

/** Runtime {@code knowledge-wiki-draft-v1} 提案的 Java 侧稳定投影。 */
public final class KnowledgeCurationDraft {

    public static final String SCHEMA_VERSION = "knowledge-wiki-draft-v1";

    private KnowledgeCurationDraft() {
    }

    public record Draft(String schemaVersion, String modelId, String promptVersion,
                        List<Proposal> proposals) {
    }

    public record Proposal(String action, UUID targetArticleId, String slug, String title,
                           String summary, List<String> aliases, String category, String pageType,
                           String suggestedAudience, String contentMd,
                           List<Link> links, List<Citation> citations) {
    }

    public record Link(UUID targetArticleId, String targetSlug, String relation, String label) {
    }

    public record Citation(String quote, String locator) {
    }
}
