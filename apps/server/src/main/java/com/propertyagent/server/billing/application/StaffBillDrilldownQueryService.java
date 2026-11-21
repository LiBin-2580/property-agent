package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
public class StaffBillDrilldownQueryService implements StaffBillDrilldownQuery {
    private final NamedParameterJdbcTemplate jdbc;
    private final BillingRepository bills;
    private final BillingPropertyQueryService properties;

    public StaffBillDrilldownQueryService(
            NamedParameterJdbcTemplate jdbc,
            BillingRepository bills,
            BillingPropertyQueryService properties) {
        this.jdbc = jdbc;
        this.bills = bills;
        this.properties = properties;
    }

    private TenantContext scope() {
        var ctx = Objects.requireNonNull(TenantContext.current(), "Missing staff scope");
        bills.activateContext(ctx);
        return ctx;
    }

    private record Balance(UUID unit, long count, BigDecimal unpaid) {}

    private static class Group {
        final UUID id;
        final String name;
        String hint;
        long count;
        BigDecimal unpaid = BigDecimal.ZERO;

        Group(BillingPropertyQueryService.UnitBillingBrief unit) {
            id = unit.primaryPayerId();
            name = unit.primaryPayerName() == null ? "姓名未记录" : unit.primaryPayerName();
            hint = unit.unitName();
        }

        void add(Balance balance, String unitName) {
            count += balance.count();
            unpaid = unpaid.add(balance.unpaid());
            if (unitName.compareTo(hint) < 0) hint = unitName;
        }

        Payer row() {
            return new Payer(id, name, hint, count, unpaid.toPlainString());
        }
    }

    @Override
    public Page<Payer> payers(
            YearMonth period, LocalDate date, Integer days, int offset, int limit) {
        var ctx = scope();
        List<Balance> units =
                jdbc.query(
                        "SELECT unit_id, count(*), sum(unpaid_amount)"
                                + UnpaidBillSelection.FROM_MATCHING
                                + " GROUP BY unit_id",
                        UnpaidBillSelection.params(ctx, period, date, days),
                        (rs, n) ->
                                new Balance(
                                        rs.getObject(1, UUID.class),
                                        rs.getLong(2),
                                        rs.getBigDecimal(3)));
        Map<UUID, Group> groups = new HashMap<>();
        for (int i = 0; i < units.size(); i += 512) {
            var batch = units.subList(i, Math.min(i + 512, units.size()));
            Map<UUID, Balance> byUnit = new HashMap<>();
            batch.forEach(row -> byUnit.put(row.unit(), row));
            for (var unit : properties.listUnits(ctx.tenantId(), byUnit.keySet())) {
                if (unit.primaryPayerId() != null) {
                    groups.computeIfAbsent(unit.primaryPayerId(), key -> new Group(unit))
                            .add(byUnit.get(unit.unitId()), unit.unitName());
                }
            }
        }
        var rows =
                groups.values().stream()
                        .map(Group::row)
                        .sorted(
                                Comparator.comparing(Payer::name)
                                        .thenComparing(Payer::unitHint)
                                        .thenComparing(Payer::id))
                        .skip(offset)
                        .limit(limit)
                        .toList();
        return new Page<>(rows, groups.size());
    }

    private record Candidate(
            UUID id,
            UUID unit,
            long version,
            String no,
            LocalDate start,
            LocalDate end,
            LocalDate due,
            String status,
            String amount,
            String paid,
            String unpaid) {}

    @Override
    public Page<Choice> choices(
            YearMonth period, LocalDate date, Integer days, UUID payerId, int offset, int limit) {
        var ctx = scope();
        Map<UUID, String> names = new HashMap<>();
        for (var unit : properties.listOwnerUnits(ctx.tenantId(), payerId)) {
            if (unit.primaryPayer()) names.put(unit.unitId(), unit.unitName());
        }
        if (names.isEmpty()) return new Page<>(List.of(), 0);
        String matchingUnits = UnpaidBillSelection.FROM_MATCHING + " AND unit_id=ANY(:units)";
        var params = UnpaidBillSelection.params(ctx, period, date, days);
        var units = names.keySet().toArray();
        params.addValue("units", new SqlArrayValue("uuid", units));
        long total =
                Objects.requireNonNull(
                        jdbc.queryForObject("SELECT count(*)" + matchingUnits, params, Long.class));
        if (offset >= total) return new Page<>(List.of(), total);
        params.addValue("units", new SqlArrayValue("uuid", units))
                .addValue("limit", limit)
                .addValue("offset", offset);
        var rows =
                jdbc.query(
                        """
SELECT id,unit_id,version,no,period_start,period_end,due_date,status,amount,paid_amount,unpaid_amount
"""
                                + matchingUnits
                                + " ORDER BY due_date, no NULLS LAST, id LIMIT :limit OFFSET"
                                + " :offset",
                        params,
                        (rs, n) ->
                                new Candidate(
                                        rs.getObject(1, UUID.class),
                                        rs.getObject(2, UUID.class),
                                        rs.getLong(3),
                                        rs.getString(4),
                                        rs.getObject(5, LocalDate.class),
                                        rs.getObject(6, LocalDate.class),
                                        rs.getObject(7, LocalDate.class),
                                        rs.getString(8),
                                        rs.getBigDecimal(9).toPlainString(),
                                        rs.getBigDecimal(10).toPlainString(),
                                        rs.getBigDecimal(11).toPlainString()));
        var bindings =
                properties.primaryBindingIds(
                        ctx.tenantId(),
                        rows.stream().map(Candidate::unit).distinct().toList(),
                        payerId);
        return new Page<>(
                rows.stream()
                        .map(
                                row ->
                                        new Choice(
                                                row.id(),
                                                row.version(),
                                                Objects.requireNonNull(
                                                        bindings.get(row.unit()),
                                                        "Expected primary binding in the same"
                                                            + " snapshot"),
                                                row.no(),
                                                names.get(row.unit()),
                                                row.start(),
                                                row.end(),
                                                row.due(),
                                                row.status(),
                                                row.amount(),
                                                row.paid(),
                                                row.unpaid()))
                        .toList(),
                total);
    }

    @Override
    public boolean matches(
            YearMonth period,
            LocalDate date,
            Integer days,
            UUID payerId,
            UUID billId,
            long version,
            UUID bindingId) {
        var ctx = scope();
        var params =
                UnpaidBillSelection.params(ctx, period, date, days)
                        .addValue("bill", billId)
                        .addValue("version", version);
        var units =
                jdbc.queryForList(
                        "SELECT unit_id"
                                + UnpaidBillSelection.FROM_MATCHING
                                + " AND id=:bill AND version=:version",
                        params,
                        UUID.class);
        return !units.isEmpty()
                && bindingId.equals(
                        properties
                                .primaryBindingIds(ctx.tenantId(), units, payerId)
                                .get(units.get(0)));
    }
}
