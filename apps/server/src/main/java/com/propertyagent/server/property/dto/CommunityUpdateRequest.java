package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Community 更新请求（契约 CommunityUpdateRequest，FR-ADM-003）。
 */
public record CommunityUpdateRequest(
        @NotBlank @Size(max = 128) String name,
        @Size(max = 256) String address) {
}