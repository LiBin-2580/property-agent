package com.propertyagent.server.knowledge.application;

import java.time.Instant;
import java.util.UUID;

/** 单次读取的导入凭据快照。 */
public record DocumentImportCredential(
        UUID tenantId,
        String physicalKey,
        UUID communityId,
        UUID actorId,
        String requestHash,
        String status,
        String objectKey,
        boolean objectPending,
        UUID claimToken,
        Instant claimExpiresAt,
        Instant pendingSince,
        String responseJson,
        Instant expiresAt,
        Instant updatedAt,
        boolean claimActive,
        boolean retentionActive
) { }
