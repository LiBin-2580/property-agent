package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.shared.BusinessException;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Every expansion starts from the authenticated original turn, including its Shanghai statistics
 * date.
 */
@Service
public class FinanceDrilldownService {
    private final FinanceChatService chat;
    private final StaffBillDrilldownQuery ledger;
    private final FinanceDrilldownRefs refs;
    private final TransactionTemplate snapshot;
    private final JdbcTemplate jdbc;

    public FinanceDrilldownService(
            FinanceChatService chat,
            StaffBillDrilldownQuery ledger,
            FinanceDrilldownRefs refs,
            PlatformTransactionManager transactions,
            JdbcTemplate jdbc) {
        this.chat = chat;
        this.ledger = ledger;
        this.refs = refs;
        this.jdbc = jdbc;
        snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public record Payer(
            String payerGroupRef, String payerName, String unitHint, long bills, String amount) {}

    public record Bill(
            String billChoiceRef,
            String no,
            String unitName,
            LocalDate periodStart,
            LocalDate periodEnd,
            LocalDate dueDate,
            String status,
            String amount,
            String paidAmount,
            String unpaidAmount) {}

    public record Page<T>(List<T> items, long total, int offset, int limit) {}

    public record Locator(UUID billId, String version) {}

    private <T> T fromTurn(
            FinanceDrilldownRefs.Scope scope, Function<FinanceChatService.Filters, T> operation) {
        try {
            T result =
                    snapshot.execute(
                            tx -> {
                                var filters = authorized(scope);
                                jdbc.execute("SET LOCAL lock_timeout='1200ms'");
                                jdbc.execute("SET LOCAL statement_timeout='5s'");
                                return operation.apply(filters);
                            });
            // A role or the source can expire while aggregating. Use a fresh snapshot before
            // release.
            authorized(scope);
            return result;
        } catch (DataAccessException | TransactionException unavailable) {
            throw new BusinessException(
                    "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "暂时无法读取账单，请稍后重试。");
        }
    }

    private FinanceChatService.Filters authorized(FinanceDrilldownRefs.Scope scope) {
        var view = chat.readSource(scope.staff(), scope.turnId());
        if (!"SUCCEEDED".equals(view.status())
                || view.filters() == null
                || !"PROPERTY_FEE".equals(view.filters().feeType()))
            throw FinanceDrilldownRefs.invalid();
        return view.filters();
    }

    public Page<Payer> payers(FinanceDrilldownRefs.Scope scope, FinanceDrilldownRequest.Page page) {
        return fromTurn(
                scope,
                f -> {
                    var found =
                            ledger.payers(
                                    YearMonth.parse(f.period()),
                                    f.asOfDate(),
                                    f.minArrearsDays(),
                                    page.offset(),
                                    page.limit());
                    var items =
                            found.items().stream()
                                    .map(
                                            p ->
                                                    new Payer(
                                                            refs.group(scope, p.id()),
                                                            p.name(),
                                                            p.unitHint(),
                                                            p.bills(),
                                                            p.amount()))
                                    .toList();
                    return new Page<>(items, found.total(), page.offset(), page.limit());
                });
    }

    public Page<Bill> bills(
            FinanceDrilldownRefs.Scope scope, FinanceDrilldownRequest.Payer request) {
        return fromTurn(
                scope,
                f -> {
                    UUID payer = refs.openGroup(scope, request.ref());
                    var page = request.page();
                    var found =
                            ledger.choices(
                                    YearMonth.parse(f.period()),
                                    f.asOfDate(),
                                    f.minArrearsDays(),
                                    payer,
                                    page.offset(),
                                    page.limit());
                    if (found.total() == 0) throw FinanceDrilldownRefs.invalid();
                    var items =
                            found.items().stream()
                                    .map(
                                            b ->
                                                    new Bill(
                                                            refs.choice(
                                                                    scope,
                                                                    payer,
                                                                    b.id(),
                                                                    b.version(),
                                                                    b.bindingId()),
                                                            b.no(),
                                                            b.unitName(),
                                                            b.periodStart(),
                                                            b.periodEnd(),
                                                            b.dueDate(),
                                                            b.status(),
                                                            b.amount(),
                                                            b.paidAmount(),
                                                            b.unpaidAmount()))
                                    .toList();
                    return new Page<>(items, found.total(), page.offset(), page.limit());
                });
    }

    public Locator resolve(FinanceDrilldownRefs.Scope scope, String token) {
        return fromTurn(
                scope,
                f -> {
                    var b = refs.openChoice(scope, token);
                    if (!ledger.matches(
                            YearMonth.parse(f.period()),
                            f.asOfDate(),
                            f.minArrearsDays(),
                            b.payerId(),
                            b.billId(),
                            b.version(),
                            b.bindingId())) throw FinanceDrilldownRefs.invalid();
                    return new Locator(b.billId(), Long.toString(b.version()));
                });
    }
}
