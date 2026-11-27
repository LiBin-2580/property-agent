package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 策展作业状态与逐页提案（契约 KnowledgeCurationJobResponse，P018）。 */
public record KnowledgeCurationJobResponse(
        UUID jobId,
        String jobType,
        String status,
        String errorCode,
        List<KnowledgeCurationProposalItem> proposals,
        Instant createdAt,
        Instant updatedAt
) {
}
