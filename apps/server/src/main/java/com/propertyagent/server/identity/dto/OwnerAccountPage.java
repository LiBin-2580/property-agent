package com.propertyagent.server.identity.dto;

import java.util.List;

/**
 * 业主账号分页响应（契约 OwnerAccountPage）。
 */
public record OwnerAccountPage(
        long offset,
        int limit,
        long total,
        List<OwnerAccountResponse> items) {
}