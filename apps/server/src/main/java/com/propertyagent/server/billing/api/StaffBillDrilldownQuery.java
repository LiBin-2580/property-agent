package com.propertyagent.server.billing.api;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** Internal finance read port. Raw identifiers stay on the Java side of option selection. */
public interface StaffBillDrilldownQuery {
    record Page<T>(List<T> items, long total) {}

    record Payer(UUID id, String name, String unitHint, long bills, String amount) {}

    record Choice(
            UUID id,
            long version,
            UUID bindingId,
            String no,
            String unitName,
            LocalDate periodStart,
            LocalDate periodEnd,
            LocalDate dueDate,
            String status,
            String amount,
            String paidAmount,
            String unpaidAmount) {}

    Page<Payer> payers(YearMonth period, LocalDate date, Integer days, int offset, int limit);

    Page<Choice> choices(
            YearMonth period, LocalDate date, Integer days, UUID payerId, int offset, int limit);

    boolean matches(
            YearMonth period,
            LocalDate date,
            Integer days,
            UUID payerId,
            UUID billId,
            long version,
            UUID bindingId);
}
