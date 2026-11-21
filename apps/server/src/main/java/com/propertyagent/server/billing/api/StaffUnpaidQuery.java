package com.propertyagent.server.billing.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/** Authorized staff read. The caller owns the current scope and repeatable-read transaction. */
public interface StaffUnpaidQuery {
    Result read(YearMonth period, LocalDate asOfDate, Integer minArrearsDays);

    record Result(long people, long bills, String amount, long unassignedBills,
                  String unassignedAmount, List<String> billNos, Instant readAt) {}
}
