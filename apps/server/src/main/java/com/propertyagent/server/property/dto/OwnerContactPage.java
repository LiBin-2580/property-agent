package com.propertyagent.server.property.dto;

import java.util.List;

/**
 * 业主联系人分页响应（契约 OwnerContactPage）。
 */
public record OwnerContactPage(
        long offset,
        int limit,
        long total,
        List<OwnerContactResponse> items) {
}