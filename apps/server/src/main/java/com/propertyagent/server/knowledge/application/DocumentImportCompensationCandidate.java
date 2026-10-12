package com.propertyagent.server.knowledge.application;

import java.time.Instant;
import java.util.UUID;

/** FAILED 凭据所持有的待补偿对象；只用于限量内部清理。 */
public record DocumentImportCompensationCandidate(
        UUID tenantId,
        UUID communityId,
        String physicalKey,
        UUID claimToken,
        String objectKey,
        Instant pendingSince
) { }
