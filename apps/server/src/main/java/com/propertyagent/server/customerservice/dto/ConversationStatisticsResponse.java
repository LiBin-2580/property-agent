package com.propertyagent.server.customerservice.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/**
 * 对话统计响应（契约 ConversationStatisticsResponse，FR-CS-011/AC-047）。
 *
 * <p>状态指标来自同一一致性数据库快照可见的当前事实；事件指标仅纳入快照可见
 * 且 createdAt 不晚于 asOf 的事实；历史 statDate 只选择 cohort，不回放历史状态。
 * 计数为各自谓词独立统计，加和不承诺等于 totalCount。
 * firstResponseMedianSeconds 偶数样本取中间两个值的算术平均并保留小数；
 * 零样本时为 null 且样本数为 0（前端显示"暂无样本"），与查询故障区分。</p>
 */
public record ConversationStatisticsResponse(
        LocalDate statDate,
        String timeZone,
        Instant asOf,
        long totalCount,
        long openCount,
        long humanTakeoverCount,
        long resolvedCount,
        long unansweredCount,
        Double firstResponseMedianSeconds,
        long firstResponseSampleCount,
        Map<String, Long> sourceCounts,
        String intentTopicAvailability) {

    /** 时区固定 Asia/Shanghai（契约 const）。 */
    public static final String TIME_ZONE = "Asia/Shanghai";

    /** Intent 主题按 B04-D22 暂缓，单项 unavailable。 */
    public static final String INTENT_UNAVAILABLE = "UNAVAILABLE";
}
