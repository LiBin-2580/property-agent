package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.api.StaffLoopBillingQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class StaffLoopBillingQueryService implements StaffLoopBillingQuery {
    private final BillingRepository repo;
    private final NamedParameterJdbcTemplate jdbc;
    private final StaffUnpaidQuery totals;
    private final BillingPropertyQueryService units;

    public StaffLoopBillingQueryService(
            BillingRepository repo,
            NamedParameterJdbcTemplate jdbc,
            StaffUnpaidQuery totals,
            BillingPropertyQueryService units) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.totals = totals;
        this.units = units;
    }

    private TenantContext scope() {
        var ctx = Objects.requireNonNull(TenantContext.current(), "Missing tool scope");
        repo.activateContext(ctx);
        return ctx;
    }

    private record Row(String billNo, UUID unitId, LocalDate due, String unpaid) {}

    @Override
    public Unpaid unpaid(YearMonth month, LocalDate asOfDate, Integer minDays) {
        var ctx = scope();
        var sum = totals.read(month, asOfDate, minDays);
        var rows =
                jdbc.query(
                        "SELECT no,unit_id,due_date,unpaid_amount"
                                + UnpaidBillSelection.FROM_MATCHING
                                + " ORDER BY no NULLS LAST,id LIMIT 20",
                        UnpaidBillSelection.params(ctx, month, asOfDate, minDays),
                        (r, i) ->
                                new Row(
                                        r.getString(1),
                                        r.getObject(2, UUID.class),
                                        r.getObject(3, LocalDate.class),
                                        r.getBigDecimal(4).toPlainString()));
        if (rows.isEmpty()) return new Unpaid(sum, List.of());
        var names =
                units
                        .listUnits(
                                ctx.tenantId(), rows.stream().map(Row::unitId).distinct().toList())
                        .stream()
                        .collect(
                                Collectors.toMap(
                                        BillingPropertyQueryService.UnitBillingBrief::unitId,
                                        Function.identity()));
        return new Unpaid(
                sum,
                rows.stream()
                        .map(
                                r -> {
                                    var u = names.get(r.unitId());
                                    return new BillLine(
                                            r.billNo(),
                                            u == null ? null : u.unitName(),
                                            u == null ? null : u.primaryPayerName(),
                                            r.due(),
                                            r.unpaid());
                                })
                        .toList());
    }

    @Override
    public Receipts receipts(YearMonth m) {
        var ctx = scope();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Instant readAt =
                jdbc.getJdbcOperations()
                        .queryForObject(
                                "SELECT statement_timestamp()",
                                (rs, n) -> rs.getTimestamp(1).toInstant());
        var rows =
                repo.receiptTrend(
                        ctx,
                        m.atDay(1).atStartOfDay(zone).toInstant(),
                        m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(),
                        readAt);
        BigDecimal registered = new BigDecimal("0.00"), adjusted = registered;
        for (var row : rows) {
            registered = registered.add(row.registered());
            adjusted = adjusted.add(row.adjusted());
        }
        return new Receipts(
                m.toString(),
                "PAYMENT_DATE",
                registered.toPlainString(),
                adjusted.toPlainString(),
                registered.subtract(adjusted).toPlainString(),
                readAt);
    }

    private MapSqlParameterSource scoped(TenantContext s) {
        return new MapSqlParameterSource("t", s.tenantId()).addValue("c", s.communityId());
    }

    @Override
    public Map<UUID, String> numbers(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var ctx = scope();
        Map<UUID, String> found = new HashMap<>();
        jdbc.query(
                "SELECT id,no FROM bill WHERE tenant_id=:t AND community_id=:c AND id IN (:ids)",
                scoped(ctx).addValue("ids", ids),
                r -> {
                    found.put(r.getObject(1, UUID.class), r.getString(2));
                });
        return found;
    }

    @Override
    public List<UUID> idsForNumbers(List<String> nos) {
        var ctx = scope();
        var rows =
                jdbc.query(
                        "SELECT id,no FROM bill WHERE tenant_id=:t AND community_id=:c AND no IN"
                            + " (:nos) LIMIT 21",
                        scoped(ctx).addValue("nos", nos),
                        (r, i) -> Map.entry(r.getString(2), r.getObject(1, UUID.class)));
        if (rows.size() != nos.size()
                || rows.stream().map(Map.Entry::getKey).distinct().count() != nos.size())
            throw new BusinessException(
                    "BILL_SELECTION_UNAVAILABLE",
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "账单未找到或编号无法唯一定位");
        return rows.stream().map(Map.Entry::getValue).toList();
    }
}
