package com.propertyagent.server.billing.application;

import com.propertyagent.server.shared.TenantContext;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.sql.Types;
import java.time.LocalDate;
import java.time.YearMonth;

/** One definition of membership for the finance chat summary, payer rows and selected bill. */
final class UnpaidBillSelection {
    private UnpaidBillSelection() {}

    static final String FROM_MATCHING =
            """
             FROM bill WHERE tenant_id=:tenant AND community_id=:community
               AND fee_type='PROPERTY_FEE' AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID')
               AND unpaid_amount>0 AND period_start<=:last AND period_end>=:first
               AND (CAST(:days AS integer) IS NULL OR CAST(:asOf AS date)-due_date>=:days)
            """;

    static MapSqlParameterSource params(
            TenantContext ctx, YearMonth period, LocalDate asOf, Integer days) {
        return new MapSqlParameterSource("tenant", ctx.tenantId())
                .addValue("community", ctx.communityId())
                .addValue("first", period.atDay(1))
                .addValue("last", period.atEndOfMonth())
                .addValue("days", days, Types.INTEGER)
                .addValue("asOf", asOf);
    }
}
