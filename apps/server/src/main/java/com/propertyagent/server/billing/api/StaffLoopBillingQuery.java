package com.propertyagent.server.billing.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Projection for the read-only staff loop; physical identifiers stay inside Java. */
public interface StaffLoopBillingQuery {
    record BillLine(
            String billNo,
            String unitName,
            String payerName,
            LocalDate dueDate,
            String unpaidAmount) {}

    record Unpaid(StaffUnpaidQuery.Result totals, List<BillLine> items) {}

    record Receipts(
            String period,
            String basis,
            String registeredAmount,
            String adjustedAmount,
            String netAmount,
            Instant readAt) {}

    Unpaid unpaid(YearMonth month, LocalDate asOfDate, Integer minDays);

    Receipts receipts(YearMonth month);

    Map<UUID, String> numbers(Collection<UUID> ids);

    List<UUID> idsForNumbers(List<String> billNos);
}
