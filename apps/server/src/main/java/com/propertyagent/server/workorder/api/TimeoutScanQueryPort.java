package com.propertyagent.server.workorder.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 超时扫描查询端口（@NamedInterface，供 workflow 超时扫描使用）。
 *
 * <p>workflow 的 WorkOrderTimeoutTaskHandler 依赖此端口，禁止直接依赖 WorkOrderRepository。
 */
public interface TimeoutScanQueryPort {

    /** 激活 RLS 上下文（设置 GUC app.tenant_id / app.community_id）。 */
    void activateContext(UUID tenantId, UUID communityId);

    /** 查询当前租户/小区内已超时的工单候选列表。 */
    List<TimeoutCandidate> findTimeoutCandidates(Instant now);

    record TimeoutCandidate(
            UUID id,
            UUID tenantId,
            UUID communityId,
            String status,
            Instant occurredAt,
            String occurrenceKey,
            int acceptanceMinutes,
            int inspectionHours
    ) {}
}
