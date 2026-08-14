package com.propertyagent.server.identity.dto;

import java.util.List;
import java.util.UUID;

/**
 * 当前内部账号信息响应（契约 InternalMeResponse）。
 */
public record InternalMeResponse(
        UUID accountId,
        String username,
        String displayName,
        List<String> roles,
        UUID tenantId,
        UUID communityId,
        String communityName) {
}