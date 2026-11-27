package com.propertyagent.server.knowledge.application;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * {@code knowledge-wiki-draft-v1} 的 Java 侧严格解析与语义校验。
 *
 * <p>Runtime 已做 Pydantic 严格校验；Java 仍独立校验，避免跨进程契约漂移或
 * 被伪造响应绕过。任何结构、枚举、长度、slug 或目标页错误都直接失败，
 * 不降级写入垃圾文本。</p>
 */
public final class KnowledgeCurationDraftParser {

    static final int MAX_PROPOSALS_PER_CHUNK = 20;
    static final int MAX_CONTENT_CHARS = 50_000;
    static final int MAX_CITATIONS = 50;
    static final int MAX_LINKS = 20;

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,127}$");
    private static final Set<String> ACTIONS = Set.of("CREATE_PAGE", "UPDATE_PAGE");
    private static final Set<String> PAGE_TYPES =
            Set.of("FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY");
    private static final Set<String> AUDIENCES = Set.of("OWNER", "STAFF");
    private static final Set<String> RELATIONS =
            Set.of("RELATED", "PREREQUISITE", "SUPERSEDES", "SEE_ALSO");

    private KnowledgeCurationDraftParser() {
    }

    public static KnowledgeCurationDraft.Draft parse(JsonNode root, Set<UUID> wikiPageIds) {
        if (root == null || !root.isObject()) {
            throw invalid("模型输出必须是 JSON 对象");
        }
        String schemaVersion = requiredText(root, "schemaVersion", 64);
        if (!KnowledgeCurationDraft.SCHEMA_VERSION.equals(schemaVersion)) {
            throw invalid("schemaVersion 必须为 knowledge-wiki-draft-v1");
        }
        String modelId = requiredText(root, "modelId", 128);
        String promptVersion = requiredText(root, "promptVersion", 64);
        JsonNode proposals = root.get("proposals");
        if (proposals == null || !proposals.isArray()) {
            throw invalid("proposals 必须是数组");
        }
        if (proposals.size() > MAX_PROPOSALS_PER_CHUNK) {
            throw invalid("单分块提案数超过 " + MAX_PROPOSALS_PER_CHUNK);
        }
        List<KnowledgeCurationDraft.Proposal> parsed = new ArrayList<>(proposals.size());
        for (JsonNode node : proposals) {
            parsed.add(parseProposal(node, wikiPageIds));
        }
        return new KnowledgeCurationDraft.Draft(schemaVersion, modelId, promptVersion, List.copyOf(parsed));
    }

    private static KnowledgeCurationDraft.Proposal parseProposal(JsonNode node, Set<UUID> wikiPageIds) {
        if (node == null || !node.isObject()) {
            throw invalid("proposal 必须是对象");
        }
        String action = requiredText(node, "action", 20);
        if (!ACTIONS.contains(action)) {
            throw invalid("未知 action");
        }
        UUID targetArticleId = optionalUuid(node, "targetArticleId");
        if ("UPDATE_PAGE".equals(action)) {
            if (targetArticleId == null || !wikiPageIds.contains(targetArticleId)) {
                throw invalid("UPDATE_PAGE 必须指向当前 Wiki 目录内的页面");
            }
        } else if (targetArticleId != null) {
            throw invalid("CREATE_PAGE 不能携带 targetArticleId");
        }
        String slug = requiredText(node, "slug", 128);
        if (!SLUG.matcher(slug).matches()) {
            throw invalid("slug 不符合小写连字符规则");
        }
        String title = requiredText(node, "title", 200);
        String summary = requiredText(node, "summary", 300);
        List<String> aliases = textList(node, "aliases", 50, 64);
        String category = optionalText(node, "category", 64);
        String pageType = optionalText(node, "pageType", 20);
        if (pageType != null && !PAGE_TYPES.contains(pageType)) {
            throw invalid("未知 pageType");
        }
        String suggestedAudience = optionalText(node, "suggestedAudience", 20);
        if (suggestedAudience == null) {
            suggestedAudience = "STAFF";
        }
        if (!AUDIENCES.contains(suggestedAudience)) {
            throw invalid("未知 suggestedAudience");
        }
        String contentMd = requiredText(node, "contentMd", MAX_CONTENT_CHARS);
        List<KnowledgeCurationDraft.Link> links = parseLinks(node.get("links"), wikiPageIds);
        List<KnowledgeCurationDraft.Citation> citations = parseCitations(node.get("citations"));
        return new KnowledgeCurationDraft.Proposal(action, targetArticleId, slug, title, summary,
                aliases, category, pageType, suggestedAudience, contentMd, links, citations);
    }

    private static List<KnowledgeCurationDraft.Link> parseLinks(JsonNode links, Set<UUID> wikiPageIds) {
        if (links == null || links.isNull()) {
            return List.of();
        }
        if (!links.isArray() || links.size() > MAX_LINKS) {
            throw invalid("links 必须是数组且不超过 " + MAX_LINKS);
        }
        List<KnowledgeCurationDraft.Link> parsed = new ArrayList<>(links.size());
        for (JsonNode link : links) {
            if (link == null || !link.isObject()) {
                throw invalid("link 必须是对象");
            }
            UUID targetArticleId = optionalUuid(link, "targetArticleId");
            String targetSlug = optionalText(link, "targetSlug", 128);
            if ((targetArticleId == null) == (targetSlug == null)) {
                throw invalid("link 必须且只能提供 targetArticleId 或 targetSlug");
            }
            if (targetArticleId != null && !wikiPageIds.contains(targetArticleId)) {
                throw invalid("link 指向目录外的页面");
            }
            if (targetSlug != null && !SLUG.matcher(targetSlug).matches()) {
                throw invalid("link targetSlug 不符合小写连字符规则");
            }
            String relation = requiredText(link, "relation", 20);
            if (!RELATIONS.contains(relation)) {
                throw invalid("未知 link relation");
            }
            parsed.add(new KnowledgeCurationDraft.Link(targetArticleId, targetSlug, relation,
                    optionalText(link, "label", 100)));
        }
        return List.copyOf(parsed);
    }

    private static List<KnowledgeCurationDraft.Citation> parseCitations(JsonNode citations) {
        if (citations == null || citations.isNull()) {
            return List.of();
        }
        if (!citations.isArray() || citations.size() > MAX_CITATIONS) {
            throw invalid("citations 必须是数组且不超过 " + MAX_CITATIONS);
        }
        List<KnowledgeCurationDraft.Citation> parsed = new ArrayList<>(citations.size());
        for (JsonNode citation : citations) {
            if (citation == null || !citation.isObject()) {
                throw invalid("citation 必须是对象");
            }
            parsed.add(new KnowledgeCurationDraft.Citation(
                    requiredText(citation, "quote", 2_000),
                    optionalText(citation, "locator", 300)));
        }
        return List.copyOf(parsed);
    }

    private static String requiredText(JsonNode node, String field, int maxLength) {
        String value = optionalText(node, field, maxLength);
        if (value == null || value.isBlank()) {
            throw invalid(field + " 不能为空");
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field, int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid(field + " 必须是字符串");
        }
        String text = value.asText();
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw invalid(field + " 超过长度上限");
        }
        return text;
    }

    private static UUID optionalUuid(JsonNode node, String field) {
        String value = optionalText(node, field, 36);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw invalid(field + " 必须是 UUID");
        }
    }

    private static List<String> textList(JsonNode node, String field, int maxItems, int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray() || value.size() > maxItems) {
            throw invalid(field + " 必须是数组且不超过 " + maxItems);
        }
        List<String> items = new ArrayList<>(value.size());
        for (JsonNode item : value) {
            if (item == null || !item.isTextual()
                    || item.asText().codePointCount(0, item.asText().length()) > maxLength) {
                throw invalid(field + " 元素必须是合法字符串");
            }
            items.add(item.asText());
        }
        return List.copyOf(items);
    }

    private static CurationDraftException invalid(String message) {
        return new CurationDraftException(message);
    }

    /** 模型输出不符合 knowledge-wiki-draft-v1。 */
    public static final class CurationDraftException extends RuntimeException {
        public CurationDraftException(String message) {
            super(message);
        }
    }
}
