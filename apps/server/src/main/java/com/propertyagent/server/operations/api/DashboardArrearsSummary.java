package com.propertyagent.server.operations.api;

/**
 * Dashboard 欠费摘要公开类型（operations.api）。
 *
 * <p>供 billing ArrearsSummaryContributor 返回，不依赖 operations.dto。
 * DashboardQueryService 负责转换为 DashboardSummaryResponse.ArrearsSummary。</p>
 */
public record DashboardArrearsSummary(int count, String amount) {}
