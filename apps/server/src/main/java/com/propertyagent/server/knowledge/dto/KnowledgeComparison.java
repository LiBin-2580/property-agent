package com.propertyagent.server.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 两份仍可见的发布版本，版本号用于刷新时重新核验来源。 */
public record KnowledgeComparison(Source left, Source right, Instant readAt, String determination) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Source(UUID id, String title, String content, String category, Long version, Instant publishedAt) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Option(UUID id, String title, String category, Long version, Instant publishedAt) {}

    public record Options(List<Option> items, long total, long offset, int limit) {}
}
