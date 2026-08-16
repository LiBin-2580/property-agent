package com.propertyagent.server.property.dto;

import java.util.UUID;

/**
 * Community 信息响应（契约 CommunityResponse，FR-ADM-003）。
 */
public record CommunityResponse(
        UUID id,
        String name,
        String address) {
}