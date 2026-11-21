package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class StaffUnpaidQueryService implements StaffUnpaidQuery {
    private final NamedParameterJdbcTemplate jdbc;
    private final BillingRepository bills;
    private final BillingPropertyQueryService properties;

    public StaffUnpaidQueryService(NamedParameterJdbcTemplate jdbc, BillingRepository bills,
                                   BillingPropertyQueryService properties) {
        this.jdbc = jdbc;
        this.bills = bills;
        this.properties = properties;
    }

    private record UnitBalance(UUID unitId, long count, BigDecimal amount, List<String> sample) {}

    // The 100-row bound applies only to displayed numbers. Totals use all matched bills.
    private static final String UNPAID = """
            WITH matches AS (
                SELECT unit_id, no, unpaid_amount, row_number() OVER (ORDER BY no NULLS LAST, id) AS position
                FROM bill WHERE tenant_id=:tenant AND community_id=:community
                  AND fee_type='PROPERTY_FEE' AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID')
                  AND unpaid_amount>0 AND period_start<=:last AND period_end>=:first
                  AND (CAST(:days AS integer) IS NULL OR CAST(:asOf AS date)-due_date>=:days)
            )
            SELECT unit_id, COUNT(*) AS bills, SUM(unpaid_amount) AS amount,
                   ARRAY_AGG(no ORDER BY position) FILTER (WHERE position<=100 AND no IS NOT NULL) AS sample
            FROM matches GROUP BY unit_id
            """;

    @Override
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DataAccessException.class)
    public Result read(YearMonth period, LocalDate asOfDate, Integer minArrearsDays) {
        TenantContext ctx = Objects.requireNonNull(TenantContext.current(), "Missing staff scope");
        bills.activateContext(ctx);
        Instant readAt = jdbc.getJdbcOperations().queryForObject("SELECT statement_timestamp()",
                (rs, row) -> rs.getTimestamp(1).toInstant());
        var params = new MapSqlParameterSource("tenant", ctx.tenantId())
                .addValue("community", ctx.communityId()).addValue("first", period.atDay(1))
                .addValue("last", period.atEndOfMonth()).addValue("days", minArrearsDays, java.sql.Types.INTEGER)
                .addValue("asOf", asOfDate);
        List<UnitBalance> units = jdbc.query(UNPAID, params, (rs, n) -> {
            var array = rs.getArray("sample");
            return new UnitBalance(rs.getObject("unit_id", UUID.class), rs.getLong("bills"),
                    rs.getBigDecimal("amount"), array == null ? List.of() : Arrays.asList((String[]) array.getArray()));
        });
        HashSet<UUID> uniquePayers = new HashSet<>();
        ArrayList<String> numbers = new ArrayList<>();
        long count = 0, unassigned = 0;
        BigDecimal total = new BigDecimal("0.00"), unassignedTotal = total;
        for (int i = 0; i < units.size(); i += 512) {
            var chunk = units.subList(i, Math.min(i + 512, units.size()));
            var payers = properties.primaryPayers(ctx.tenantId(), chunk.stream().map(UnitBalance::unitId).toList());
            for (UnitBalance unit : chunk) {
                count += unit.count();
                total = total.add(unit.amount());
                numbers.addAll(unit.sample());
                UUID payer = payers.get(unit.unitId());
                if (payer == null) {
                    unassigned += unit.count();
                    unassignedTotal = unassignedTotal.add(unit.amount());
                } else {
                    uniquePayers.add(payer);
                }
            }
        }
        numbers.sort(Comparator.naturalOrder());
        return new Result(uniquePayers.size(), count, total.toPlainString(), unassigned,
                unassignedTotal.toPlainString(), List.copyOf(numbers), readAt);
    }
}
