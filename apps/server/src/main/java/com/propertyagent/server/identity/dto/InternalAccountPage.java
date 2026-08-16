package com.propertyagent.server.identity.dto;

import java.util.List;

/**
 * 内部账号分页响应（契约 InternalAccountPage）。
 */
public record InternalAccountPage(
        long offset,
        int limit,
        long total,
        List<InternalAccountResponse> items) {
}