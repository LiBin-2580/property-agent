package com.propertyagent.server.property.dto;

import java.time.Instant;

/**
 * 台账最近编辑时间响应（契约 getCommunityLastEdit，FR-ADM-013）。
 *
 * <p>仅含 `lastEditedAt` 单字段（AC-052：响应不含操作者、来源类型或编辑历史）；
 *时间为可信 Tenant/Community 内 Community、Building、PropertyUnit 三类台账
 * 记录 `updatedAt` 的最大值，序列化为 ISO-8601 UTC。</p>
 */
public record CommunityLastEditResponse(Instant lastEditedAt) {
}
