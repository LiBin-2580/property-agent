package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.dto.BillingDtos;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.property.api.BillingPropertyQueryService.UnitBillingBrief;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.StaffReadToolSource;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class StaffBillingTools implements StaffReadToolSource {
    private static final int PAGE_SIZE = 20;
    private static final String BILLS = "admin-billing-bills";
    private static final String FEE = "费用类型 PROPERTY_FEE 物业费，PARKING_FEE 停车费";
    private static final String START = "账期起日 YYYY-MM-DD，非缴费日";
    private static final String END = "账期结束日 YYYY-MM-DD，非缴费日";
    private static final String UNIT_ID = "已知房屋 UUID，不能猜测";
    private static final String ROOM = "完整房屋名称（与台账一致），无 UUID 时使用";
    private static final String BILL_ID = "账单 UUID，和 billNo 二选一，不能猜测";
    private static final String BILL_NO = "账单编号（例如 BILL-20261116-000001），和 billId 二选一";
    private static final List<String> FINANCE = List.of("ROLE-001", "ROLE-003");
    private static final List<Column> BILL_COLUMNS = List.of(new Column("no", "账单编号"),
            new Column("room", "房屋"), new Column("feeType", "费用类型"), new Column("status", "状态"),
            new Column("dueDate", "到期日"), new Column("amount", "应收（元）"), new Column("unpaid", "未收（元）"));

    private final BillingApplicationService billing;
    private final BillSummaryApplicationService customerService;
    private final BillingRepository repository;
    private final BillingPropertyQueryService property;

    public StaffBillingTools(BillingApplicationService billing, BillSummaryApplicationService customerService,
                             BillingRepository repository, BillingPropertyQueryService property) {
        this.billing = billing;
        this.customerService = customerService;
        this.repository = repository;
        this.property = property;
    }

    @Override
    public List<Tool> tools() {
        return List.of(
                finance("billing_unpaid_people", "统计并列出未缴或逾期的主要缴费责任人；按人去重，支持物业费、账期和逾期天数",
                        Map.of("feeType", FEE, "periodStart", START, "periodEnd", END, "unitId", UNIT_ID, "unitName", ROOM,
                                "overdueOnly", "布尔值，明确问逾期时为 true", "minArrearsDays", "最少逾期自然日，整数且至少 1")),
                finance("billing_arrears", "查询逾期且未结清的账单明细和账单总数，按逾期天数筛选",
                        Map.of("feeType", FEE, "periodStart", START, "periodEnd", END, "unitId", UNIT_ID, "unitName", ROOM,
                                "minArrearsDays", "最少逾期日，整数", "maxArrearsDays", "最多逾期日，整数")),
                finance("billing_bills", "查询账单列表；按房屋、账期、费用类型或状态筛选",
                        Map.of("feeType", FEE, "periodStart", START, "periodEnd", END, "unitId", UNIT_ID, "unitName", ROOM,
                                "status", "CONFIRMED_UNPAID, PARTIALLY_PAID, PAID, CANCELLED")),
                finance("bill_detail", "指定账单详情及关联缴费记录", Map.of("billId", BILL_ID, "billNo", BILL_NO)),
                finance("bill_with_collection", "指定账单及按账单主键查询其催缴任务和进度",
                        Map.of("billId", BILL_ID, "billNo", BILL_NO)),
                new Tool("customer_service_bill", "客服权限内查看指定账单摘要（无财务内部记录）",
                        List.of("ROLE-001", "ROLE-002"), Map.of("billId", BILL_ID, "billNo", BILL_NO)),
                finance("billing_payment", "指定缴费记录及分配明细", Map.of("paymentId", "必填，已知缴费记录 UUID")),
                finance("collection_rate", "指定账期应收、实收、收缴率和现金收款额",
                        Map.of("periodStart", START, "periodEnd", END)),
                finance("billing_trend", "查询最近六个月或指定月份范围的收款趋势",
                        Map.of("startMonth", "开始月份，YYYY-MM", "endMonth", "结束月份，YYYY-MM")),
                finance("billing_standards", "查询现有收费标准",
                        Map.of("feeType", FEE, "keyword", "收费标准名称关键词", "status", "ACTIVE 或 DISABLED")));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null || ctx.operatorId() == null) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "需要员工账号");
        }
        repository.activateContext(ctx);
        return switch (tool) {
            case "billing_unpaid_people" -> unpaidPeople(ctx, filters, page);
            case "billing_arrears" -> List.of(arrears(ctx, filters, page));
            case "billing_bills" -> List.of(bills(ctx, filters, page));
            case "bill_detail" -> billDetail(billId(ctx, filters), true);
            case "bill_with_collection" -> billDetail(billId(ctx, filters), false);
            case "customer_service_bill" -> List.of(customerBill(billId(ctx, filters)));
            case "billing_payment" -> payment(requiredId(filters, "paymentId"));
            case "collection_rate" -> List.of(rate(billing.collectionRate(
                    requiredDate(filters, "periodStart"), requiredDate(filters, "periodEnd"))));
            case "billing_trend" -> List.of(trend(filters));
            case "billing_standards" -> List.of(standards(filters, page));
            default -> throw new IllegalArgumentException("Unknown billing query");
        };
    }

    private List<Section> unpaidPeople(TenantContext ctx, Map<String, Object> filters, int page) {
        String feeType = text(filters, "feeType");
        if (feeType != null && !List.of("PROPERTY_FEE", "PARKING_FEE").contains(feeType)) {
            throw clarification("请选择物业费或停车费。");
        }
        LocalDate start = date(filters, "periodStart");
        LocalDate end = date(filters, "periodEnd");
        if (start != null && end != null && end.isBefore(start)) {
            throw clarification("账期结束日应晚于或等于开始日。");
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        Object onlyOverdue = filters.get("overdueOnly");
        if (onlyOverdue != null && !(onlyOverdue instanceof Boolean)) {
            throw clarification("请说明是查所有未结清账单，还是只查已逾期账单。");
        }
        Integer minDays = days(filters, "minArrearsDays");
        boolean overdue = Boolean.TRUE.equals(onlyOverdue) || minDays != null;
        var units = repository.unpaidByUnit(ctx, feeType, unitId(ctx, filters), start, end, today, overdue, minDays);
        Map<UUID, UnitBillingBrief> currentPayers = units.isEmpty() ? Map.of()
                : property.listUnits(ctx.tenantId(), units.stream().map(BillingRepository.UnpaidUnitCount::unitId).toList())
                        .stream().collect(Collectors.toMap(UnitBillingBrief::unitId, Function.identity()));
        Map<UUID, PayerTotals> byPayer = new HashMap<>();
        long unassignedBills = 0;
        long matchingBills = 0;
        for (var counted : units) {
            matchingBills += counted.billCount();
            UnitBillingBrief unit = currentPayers.get(counted.unitId());
            if (unit == null || unit.primaryPayerId() == null) {
                unassignedBills += counted.billCount();
                continue;
            }
            byPayer.merge(unit.primaryPayerId(),
                    new PayerTotals(unit.primaryPayerName(), 1, counted.billCount(), counted.unpaid()), PayerTotals::add);
        }
        List<Row> rows = byPayer.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .skip(offset(page)).limit(PAGE_SIZE)
                .map(entry -> {
                    PayerTotals payer = entry.getValue();
                    String name = payer.name() == null ? "未显示姓名" : payer.name();
                    return row(null, "payer", name, "units", payer.units(), "bills", payer.bills(),
                            "unpaid", payer.unpaid().toPlainString());
                }).toList();
        String summary = "%s，按主要缴费责任人去重 %d 人，共 %d 张账单，其中 %d 张尚未分配责任人。统计日期 %s。"
                .formatted(overdue ? "只统计已逾期账单" : "包含未到期账单", byPayer.size(), matchingBills, unassignedBills, today);
        Section people = table("未缴人员", List.of(new Column("payer", "主要缴费责任人"), new Column("units", "关联房屋数"),
                new Column("bills", "账单数"), new Column("unpaid", "未收（元）")), rows, byPayer.size(), page, BILLS, summary);
        if (byPayer.isEmpty() && unassignedBills > 0) {
            return List.of(people, detail("待分配责任人", List.of(new Column("bills", "未分配责任人的账单数")),
                    List.of(row(null, "bills", unassignedBills)), BILLS));
        }
        return List.of(people);
    }

    private Section arrears(TenantContext ctx, Map<String, Object> filters, int page) {
        Integer minDays = days(filters, "minArrearsDays");
        var result = billing.listArrears(text(filters, "feeType"), unitId(ctx, filters), null,
                date(filters, "periodStart"), date(filters, "periodEnd"),
                minDays == null ? 1 : minDays, days(filters, "maxArrearsDays"), offset(page), PAGE_SIZE);
        var rows = result.items().stream().map(item -> row(item.billId(), "no", item.billNo(),
                "room", item.unitName(), "payer", item.ownerName(), "dueDate", item.dueDate(),
                "days", item.arrearsDays(), "unpaid", item.unpaidAmount())).toList();
        return table("逾期账单", List.of(new Column("no", "账单编号"), new Column("room", "房屋"),
                new Column("payer", "主要缴费责任人"), new Column("dueDate", "到期日"), new Column("days", "逾期天数"),
                new Column("unpaid", "未收（元）")), rows, result.total(), page, "admin-collection",
                "截至 " + result.asOfDate() + "，共 " + result.total() + " 张逾期账单。");
    }

    private Section bills(TenantContext ctx, Map<String, Object> filters, int page) {
        var result = billing.listBills(text(filters, "feeType"), text(filters, "status"), unitId(ctx, filters),
                date(filters, "periodStart"), date(filters, "periodEnd"), offset(page), PAGE_SIZE);
        var rows = result.items().stream().map(item -> billRow(item.id(), item.no(), item.unitName(), item.feeType(),
                item.status(), item.dueDate(), item.amount(), item.unpaidAmount())).toList();
        return table("账单", BILL_COLUMNS, rows, result.total(), page, BILLS, null);
    }

    private List<Section> billDetail(UUID billId, boolean includePayments) {
        var bill = billing.getBill(billId);
        Section details = detail("账单详情", BILL_COLUMNS, List.of(billRow(bill.id(), bill.no(), bill.unitName(),
                bill.feeType(), bill.status(), bill.dueDate(), bill.amount(), bill.unpaidAmount())), BILLS);
        if (!includePayments) {
            return List.of(details);
        }
        return List.of(details, detail("关联缴费记录", List.of(new Column("amount", "缴费金额（元）"),
                new Column("paidAt", "缴费时间"), new Column("method", "缴费方式")), bill.payments().stream()
                .map(item -> row(null, "amount", item.amount(), "paidAt", item.paidAt(), "method", item.method()))
                .toList(), BILLS));
    }

    private Section customerBill(UUID billId) {
        var bill = customerService.getSummary(billId);
        List<Column> columns = List.of(new Column("room", "房屋"), new Column("feeType", "费用类型"),
                new Column("status", "状态"), new Column("dueDate", "到期日"),
                new Column("amount", "应收（元）"), new Column("unpaid", "未收（元）"), new Column("arrearsDays", "逾期天数"));
        return detail("客服账单摘要", columns, List.of(row(bill.billId(), "room", bill.unitName(),
                "feeType", bill.feeType(), "status", bill.status(), "dueDate", bill.dueDate(),
                "amount", bill.amount(), "unpaid", bill.unpaidAmount(), "arrearsDays", bill.arrearsDays())), null);
    }

    private List<Section> payment(UUID id) {
        var item = billing.getPayment(id);
        return List.of(detail("缴费记录", List.of(new Column("amount", "缴费金额（元）"),
                        new Column("paidAt", "缴费时间"), new Column("method", "缴费方式")),
                        List.of(row(null, "amount", item.amount(), "paidAt", item.paidAt(), "method", item.method())), BILLS),
                detail("分配明细", List.of(new Column("no", "账单编号"), new Column("amount", "分配金额（元）")),
                        item.allocations().stream().map(entry -> row(entry.billId(), "no", entry.billNo(),
                                "amount", entry.amount())).toList(), BILLS));
    }

    private Section rate(BillingDtos.CollectionRateStats result) {
        List<Column> columns = List.of(new Column("start", "账期起日"), new Column("end", "账期结束日"),
                new Column("confirmed", "应收（元）"), new Column("collected", "已收（元）"),
                new Column("rate", "收缴率"), new Column("cash", "缴费登记（元）"));
        return detail("收缴率", columns, List.of(row(null, "start", result.periodStart(), "end", result.periodEnd(),
                "confirmed", result.confirmedAmount(), "collected", result.collectedAmount(),
                "rate", result.rate().toPlainString() + "%", "cash", result.cashReceivedAmount())), BILLS);
    }

    private Section trend(Map<String, Object> filters) {
        var result = billing.billTrend(text(filters, "startMonth"), text(filters, "endMonth"));
        return detail("收款趋势", List.of(new Column("month", "月份"), new Column("received", "登记金额（元）"),
                new Column("adjusted", "调整金额（元）"), new Column("net", "净额（元）")),
                result.monthlyReceipts().stream().map(item -> row(null, "month", item.month(),
                        "received", item.amounts().registeredAmount(), "adjusted", item.amounts().adjustedAmount(),
                        "net", item.amounts().netAmount())).toList(), BILLS);
    }

    private Section standards(Map<String, Object> filters, int page) {
        var result = billing.listChargeStandards(text(filters, "keyword"), text(filters, "feeType"),
                text(filters, "status"), offset(page), PAGE_SIZE);
        return table("收费标准", List.of(new Column("name", "名称"), new Column("feeType", "费用类型"),
                new Column("price", "单价（元）"), new Column("status", "状态"), new Column("effective", "生效日期")),
                result.items().stream().map(item -> row(item.id(), "name", item.name(), "feeType", item.feeType(),
                        "price", item.unitPrice(), "status", item.status(), "effective", item.effectiveFrom())).toList(),
                result.total(), page, "admin-billing-standards", null);
    }

    private UUID billId(TenantContext ctx, Map<String, Object> filters) {
        String number = text(filters, "billNo");
        UUID id = optionalId(filters, "billId");
        if ((id == null) == (number == null)) {
            throw clarification("请提供一个账单编号或账单 ID。");
        }
        if (id != null) {
            return id;
        }
        return repository.findBillIdByNumber(ctx, number).orElseThrow(StaffBillingTools::notFound);
    }

    private UUID unitId(TenantContext ctx, Map<String, Object> filters) {
        UUID id = optionalId(filters, "unitId");
        String room = text(filters, "unitName");
        if (room == null) {
            return id;
        }
        List<UnitBillingBrief> matches = property.listUnits(ctx.tenantId(), id == null ? null : List.of(id)).stream()
                .filter(unit -> room.equals(unit.unitName())).toList();
        if (matches.size() > 1) {
            throw clarification("房屋名称对应多条台账，请提供完整名称或房屋 ID。");
        }
        if (matches.isEmpty()) {
            throw notFound();
        }
        return matches.get(0).unitId();
    }

    private static Tool finance(String name, String description, Map<String, String> filters) {
        return new Tool(name, description, FINANCE, filters);
    }

    private static String text(Map<String, Object> filters, String key) {
        Object value = filters.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text;
        }
        throw clarification("请检查查询条件的格式。");
    }

    private static UUID optionalId(Map<String, Object> filters, String key) {
        String value = text(filters, key);
        return value == null ? null : UUID.fromString(value);
    }

    private static UUID requiredId(Map<String, Object> filters, String key) {
        UUID id = optionalId(filters, key);
        if (id == null) {
            throw clarification("请提供缴费记录 ID。");
        }
        return id;
    }

    private static LocalDate date(Map<String, Object> filters, String key) {
        String value = text(filters, key);
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (java.time.format.DateTimeParseException ex) {
            throw clarification("请按年-月-日提供账期。");
        }
    }

    private static LocalDate requiredDate(Map<String, Object> filters, String key) {
        LocalDate date = date(filters, key);
        if (date == null) {
            throw clarification("请提供收缴率的起止账期。");
        }
        return date;
    }

    private static Integer days(Map<String, Object> filters, String key) {
        Object value = filters.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number && number.longValue() >= 1 && number.longValue() <= 36500) {
            return number.intValue();
        }
        throw clarification("逾期天数应为 1 至 36500 之间的整数。");
    }

    private static BusinessException clarification(String message) {
        return new BusinessException("STAFF_ASSISTANT_INVALID_FILTER", HttpStatus.BAD_REQUEST, message);
    }

    private static BusinessException notFound() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未找到该记录。");
    }

    private static Row billRow(UUID id, String no, String room, String feeType, String status,
                               LocalDate dueDate, String amount, String unpaid) {
        return row(id, "no", no, "room", room, "feeType", feeType, "status", status,
                "dueDate", dueDate, "amount", amount, "unpaid", unpaid);
    }

    private static Row row(UUID id, Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            values.put((String) pairs[index], pairs[index + 1]);
        }
        return new Row(values, id == null ? null : id.toString());
    }

    private static long offset(int page) {
        return (page - 1L) * PAGE_SIZE;
    }

    private static Section detail(String title, List<Column> columns, List<Row> rows, String destination) {
        return new Section(title, columns, rows, (long) rows.size(), null, null, destination, null);
    }

    private static Section table(String title, List<Column> columns, List<Row> rows, long total, int page,
                                 String destination, String summary) {
        return new Section(title, columns, rows, total, page, PAGE_SIZE, destination, summary);
    }

    private record PayerTotals(String name, long units, long bills, BigDecimal unpaid) {
        PayerTotals add(PayerTotals other) {
            return new PayerTotals(name, units + other.units, bills + other.bills, unpaid.add(other.unpaid));
        }
    }
}
