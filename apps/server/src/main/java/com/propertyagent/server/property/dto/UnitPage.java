package com.propertyagent.server.property.dto;

import java.util.List;

/**
 * 房屋分页响应（契约 UnitPage）。
 */
public record UnitPage(
        long offset,
        int limit,
        long total,
        List<UnitResponse> items) {
}