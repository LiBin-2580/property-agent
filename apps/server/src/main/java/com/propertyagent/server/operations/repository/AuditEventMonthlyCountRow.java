package com.propertyagent.server.operations.repository;

import java.time.LocalDate;

/** Repository 内部使用的月份聚合结果。 */
public class AuditEventMonthlyCountRow {

    private LocalDate month;
    private long eventCount;

    public LocalDate getMonth() {
        return month;
    }

    public void setMonth(LocalDate month) {
        this.month = month;
    }

    public long getEventCount() {
        return eventCount;
    }

    public void setEventCount(long eventCount) {
        this.eventCount = eventCount;
    }
}
