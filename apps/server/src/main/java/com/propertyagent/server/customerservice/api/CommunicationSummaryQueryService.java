package com.propertyagent.server.customerservice.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 催缴详情人工沟通摘要只读端口（14.f，FR-COL-004）。
 *
 * <p>摘要级语义：只返回消息计数、最近时间与最近方向（sender_type），不返回任何消息正文；
 * 普通会话按业主+房屋维度聚合并明确不是任务专属，不与欠费任务建立绑定关系，
 * 避免把不同主题客服对话错绑到欠费任务（P015 14.f Not Ready 警告）。</p>
 */
public interface CommunicationSummaryQueryService {

    /**
     * 查询该业主/房屋的沟通摘要。
     *
     * @param sinceInclusive 近期普通会话消息的窗口起点（含）；催缴通知专用会话统计不受窗口限制
     */
    CommunicationSummary summary(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                 UUID unitId, Instant sinceInclusive);

    record CommunicationSummary(
            long notificationMessageCount,
            Instant notificationLastMessageAt,
            String notificationLastDirection,
            long recentMessageCount,
            Instant recentLastMessageAt) {
    }
}
