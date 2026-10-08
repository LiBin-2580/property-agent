package com.propertyagent.server.customerservice.dto;

/**
 * 统计聚合查询行（ConversationStatsMapper 内部映射对象，不直接出协议层）。
 *
 * <p>sourceCounts 的渠道列按 MessageChannel 五值展开，避免 map 动态键映射；
 * 各计数为各自谓词独立统计，加和不承诺等于 totalCount（契约 ConversationStatisticsResponse）。</p>
 */
public class ConversationStatsAggregate {

    private long totalCount;
    private long openCount;
    private long humanTakeoverCount;
    private long resolvedCount;
    private long unansweredCount;
    private Double firstResponseMedianSeconds;
    private long firstResponseSampleCount;
    private long chOwnerWeb;
    private long chWechat;
    private long chPhone;
    private long chOffline;
    private long chOther;

    public long getTotalCount() { return totalCount; }
    public void setTotalCount(long totalCount) { this.totalCount = totalCount; }
    public long getOpenCount() { return openCount; }
    public void setOpenCount(long openCount) { this.openCount = openCount; }
    public long getHumanTakeoverCount() { return humanTakeoverCount; }
    public void setHumanTakeoverCount(long humanTakeoverCount) { this.humanTakeoverCount = humanTakeoverCount; }
    public long getResolvedCount() { return resolvedCount; }
    public void setResolvedCount(long resolvedCount) { this.resolvedCount = resolvedCount; }
    public long getUnansweredCount() { return unansweredCount; }
    public void setUnansweredCount(long unansweredCount) { this.unansweredCount = unansweredCount; }
    public Double getFirstResponseMedianSeconds() { return firstResponseMedianSeconds; }
    public void setFirstResponseMedianSeconds(Double firstResponseMedianSeconds) {
        this.firstResponseMedianSeconds = firstResponseMedianSeconds;
    }
    public long getFirstResponseSampleCount() { return firstResponseSampleCount; }
    public void setFirstResponseSampleCount(long firstResponseSampleCount) {
        this.firstResponseSampleCount = firstResponseSampleCount;
    }
    public long getChOwnerWeb() { return chOwnerWeb; }
    public void setChOwnerWeb(long chOwnerWeb) { this.chOwnerWeb = chOwnerWeb; }
    public long getChWechat() { return chWechat; }
    public void setChWechat(long chWechat) { this.chWechat = chWechat; }
    public long getChPhone() { return chPhone; }
    public void setChPhone(long chPhone) { this.chPhone = chPhone; }
    public long getChOffline() { return chOffline; }
    public void setChOffline(long chOffline) { this.chOffline = chOffline; }
    public long getChOther() { return chOther; }
    public void setChOther(long chOther) { this.chOther = chOther; }
}
