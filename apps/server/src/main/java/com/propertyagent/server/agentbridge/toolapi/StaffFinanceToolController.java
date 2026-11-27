package com.propertyagent.server.agentbridge.toolapi;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.agentbridge.queryloop.AssistantChatQuota;
import com.propertyagent.server.agentbridge.queryloop.LoopToolAuthority;
import com.propertyagent.server.agentbridge.queryloop.StaffToolCatalog;
import com.propertyagent.server.approval.api.StaffApprovalQueryPort;
import com.propertyagent.server.billing.api.StaffBillingQueryPort;
import com.propertyagent.server.billing.api.StaffLoopBillingQuery;
import com.propertyagent.server.collection.api.StaffCollectionTaskQuery;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.operations.api.StaffAuditExceptionQueryPort;
import com.propertyagent.server.operations.api.StaffAuditQueryPort;
import com.propertyagent.server.operations.api.StaffDashboardQueryPort;
import com.propertyagent.server.customerservice.api.StaffConversationStatsPort;
import com.propertyagent.server.workorder.api.StaffWorkOrderQueryPort;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/internal/agent-tools")
public class StaffFinanceToolController {
    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(StaffFinanceToolController.class);
    private static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();
    private static final Set<String> FIELDS =
            Set.of("turnId", "tenantId", "communityId", "actorId", "stepNo", "arguments");
    private final LoopToolAuthority authority;
    private final StaffToolCatalog catalog;
    private final StaffLoopBillingQuery bills;
    private final StaffCollectionTaskQuery collections;
    private final StaffAuditQueryPort auditEvents;
    private final StaffApprovalQueryPort approvals;
    private final StaffAuditExceptionQueryPort auditExceptions;
    private final StaffBillingQueryPort billingDetails;
    private final StaffDashboardQueryPort dashboard;
    private final KnowledgeSearchService knowledge;
    private final StaffWorkOrderQueryPort workOrders;
    private final StaffConversationStatsPort conversations;
    private final Clock clock;
    private final boolean configured;
    private final TransactionTemplate readTool;
    private final TransactionTemplate recheck;
    private final TransactionTemplate charge;
    private final JdbcTemplate db;
    private final AssistantChatQuota quota;

    public StaffFinanceToolController(
            LoopToolAuthority authority,
            StaffToolCatalog catalog,
            StaffLoopBillingQuery bills,
            StaffCollectionTaskQuery collections,
            StaffAuditQueryPort auditEvents,
            StaffApprovalQueryPort approvals,
            StaffAuditExceptionQueryPort auditExceptions,
            StaffBillingQueryPort billingDetails,
            StaffDashboardQueryPort dashboard,
            KnowledgeSearchService knowledge,
            StaffWorkOrderQueryPort workOrders,
            StaffConversationStatsPort conversations,
            PlatformTransactionManager transactions,
            JdbcTemplate db,
            String active,
            String previous) {
        this(authority, catalog, bills, collections, auditEvents, approvals, auditExceptions,
                billingDetails, dashboard, knowledge, workOrders, conversations, transactions, db,
                new AssistantChatQuota(db, 10, 120, 600, 30, 10), Clock.systemUTC(),
                active, previous);
    }

    @Autowired
    public StaffFinanceToolController(
            LoopToolAuthority authority,
            StaffToolCatalog catalog,
            StaffLoopBillingQuery bills,
            StaffCollectionTaskQuery collections,
            StaffAuditQueryPort auditEvents,
            StaffApprovalQueryPort approvals,
            StaffAuditExceptionQueryPort auditExceptions,
            StaffBillingQueryPort billingDetails,
            StaffDashboardQueryPort dashboard,
            KnowledgeSearchService knowledge,
            StaffWorkOrderQueryPort workOrders,
            StaffConversationStatsPort conversations,
            PlatformTransactionManager transactions,
            JdbcTemplate db,
            AssistantChatQuota quota,
            Clock clock,
            @Value("${service-auth.active-secret:}") String active,
            @Value("${service-auth.previous-secret:}") String previous) {
        this.authority = authority;
        this.catalog = catalog;
        this.bills = bills;
        this.collections = collections;
        this.auditEvents = auditEvents;
        this.approvals = approvals;
        this.auditExceptions = auditExceptions;
        this.billingDetails = billingDetails;
        this.dashboard = dashboard;
        this.knowledge = knowledge;
        this.workOrders = workOrders;
        this.conversations = conversations;
        this.clock = clock;
        this.readTool = new TransactionTemplate(transactions);
        this.db = db;
        this.quota = quota;
        this.readTool.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.readTool.setTimeout(8);
        this.recheck = new TransactionTemplate(transactions);
        this.recheck.setReadOnly(true);
        this.recheck.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.recheck.setTimeout(4);
        this.charge = new TransactionTemplate(transactions);
        this.charge.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.charge.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.charge.setTimeout(4);
        this.configured =
                !active.isBlank()
                        && !"dev-placeholder-key".equals(active.strip())
                        && !"dev-placeholder-key".equals(previous.strip());
    }

    public record Reply(long rows, Object data) {}

    private record Input(
            UUID turnId,
            UUID tenantId,
            UUID communityId,
            UUID actorId,
            int stepNo,
            JsonNode arguments) {}

    private record Task(String billNo, String status, int stage, java.time.Instant nextActionAt) {}

    private static UUID id(JsonNode obj, String field) {
        var v = obj.path(field);
        if (!v.isTextual()) throw StaffToolCatalog.invalid();
        UUID id = UUID.fromString(v.textValue());
        if (!id.toString().equalsIgnoreCase(v.textValue())) throw StaffToolCatalog.invalid();
        return id;
    }

    private Input input(String raw) {
        try {
            if (raw.length() > 8192) throw StaffToolCatalog.invalid();
            var doc = JSON.readTree(raw);
            Set<String> keys = new HashSet<>();
            doc.fieldNames().forEachRemaining(keys::add);
            var n = doc.path("stepNo");
            if (!keys.equals(FIELDS)
                    || !n.isIntegralNumber()
                    || !n.canConvertToInt()
                    || n.intValue() < 1
                    || n.intValue() > catalog.maxToolSteps()
                    || !doc.path("arguments").isObject()) throw StaffToolCatalog.invalid();
            return new Input(
                    id(doc, "turnId"),
                    id(doc, "tenantId"),
                    id(doc, "communityId"),
                    id(doc, "actorId"),
                    n.intValue(),
                    doc.get("arguments"));
        } catch (java.io.IOException | IllegalArgumentException | NullPointerException invalid) {
            throw StaffToolCatalog.invalid();
        }
    }

    private void requireRuntime(String sender) {
        if (!configured || !"agent-runtime".equals(sender))
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "调用服务无权读取");
        if (!catalog.available())
            throw new BusinessException(
                    "TOOL_CATALOG_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "查询工具目录不可用");
    }

    @PostMapping(path = "/staff-query-permission", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Boolean>> maySend(
            @RequestHeader("X-Service-Id") String sender, @RequestBody String raw) {
        requireRuntime(sender);
        UUID turn;
        TenantContext ctx;
        try {
            if (raw.length() > 1024) throw StaffToolCatalog.invalid();
            var doc = JSON.readTree(raw);
            if (doc == null || !doc.isObject() || doc.size() != 4) throw StaffToolCatalog.invalid();
            turn = id(doc, "turnId");
            ctx =
                    new TenantContext(
                            id(doc, "tenantId"), id(doc, "communityId"), id(doc, "actorId"));
        } catch (java.io.IOException | IllegalArgumentException malformed) {
            throw StaffToolCatalog.invalid();
        }
        try (var ignored = TenantContext.bind(ctx)) {
            recheck.executeWithoutResult(
                    tx ->
                            authority.recheck(
                                    turn, ctx.tenantId(), ctx.communityId(), ctx.operatorId()));
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of("allowed", true));
    }

    @PostMapping(path = "/staff-query/{toolId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Reply> read(
            @PathVariable String toolId,
            @RequestHeader("X-Service-Id") String sender,
            @RequestBody String raw) {
        requireRuntime(sender);
        Input call = input(raw);
        var scope = new TenantContext(call.tenantId(), call.communityId(), call.actorId());
        try (var ignored = TenantContext.bind(scope)) {
            charge.executeWithoutResult(
                    tx -> {
                        var grant =
                                authority.authorize(
                                        call.turnId(), call.tenantId(), call.communityId(), call.actorId());
                        validateTool(toolId, call, grant);
                        if (StaffToolCatalog.UNPAID.equals(toolId)) unpaidFilters(call, grant);
                        quota.admitTool(scope, call.turnId(), call.stepNo(), toolId + "\n" + call.arguments());
                    });
            // Store only the approved filters if a real database read rolls its transaction back.
            var attemptedUnpaid =
                    new java.util.concurrent.atomic.AtomicReference<FinanceChatService.Filters>();
            Reply result;
            try {
                result =
                        LoopToolAuthority.readWithSerializationRetry(
                                readTool,
                                () -> {
                                    attemptedUnpaid.set(null);
                                    db.execute("SET LOCAL lock_timeout='1200ms'");
                                    db.execute("SET LOCAL statement_timeout='6s'");
                                    var grant =
                                            authority.authorize(
                                                    call.turnId(),
                                                    call.tenantId(),
                                                    call.communityId(),
                                                    call.actorId());
                                    validateTool(toolId, call, grant);
                                    return switch (toolId) {
                                        case StaffToolCatalog.UNPAID -> {
                                            var effective = unpaidFilters(call, grant);
                                            attemptedUnpaid.set(effective);
                                            yield unpaid(call, effective, grant.saveSelection());
                                        }
                                        case StaffToolCatalog.RECEIPTS ->
                                                new Reply(
                                                        1,
                                                        bills.receipts(
                                                                YearMonth.parse(
                                                                        call.arguments()
                                                                                .get("period")
                                                                                .textValue())));
                                        case StaffToolCatalog.BILLS ->
                                                billDetails(call, grant);
                                        case StaffToolCatalog.ARREARS ->
                                                arrears(call, grant);
                                        case StaffToolCatalog.CHARGE_STANDARD ->
                                                chargeStandards(call, grant);
                                        case StaffToolCatalog.TASKS ->
                                                tasks(call.arguments(), grant.fixedBillNos());
                                        case StaffToolCatalog.AUDIT -> audit(call, grant);
                                        case StaffToolCatalog.APPROVAL -> approvals(call, grant);
                                        case StaffToolCatalog.AUDIT_EXCEPTION ->
                                                auditExceptionCases(call, grant);
                                        case StaffToolCatalog.DASHBOARD ->
                                                dashboardOverview(call, grant);
                                        case StaffToolCatalog.KNOWLEDGE ->
                                                knowledgeSearch(call, grant);
                                        case StaffToolCatalog.WORK_ORDER ->
                                                workOrderOverview(call, grant);
                                        case StaffToolCatalog.CONVERSATION ->
                                                conversationOverview(call, grant);
                                        default -> throw StaffToolCatalog.invalid();
                                    };
                                });
            } catch (DataAccessException failure) {
                var cause = failure.getMostSpecificCause();
                LOG.warn(
                        "staff_query_tool_read_failed tool={} state={}",
                        toolId,
                        cause instanceof java.sql.SQLException sql
                                ? sql.getSQLState()
                                : "unavailable");
                if (attemptedUnpaid.get() != null)
                    LoopToolAuthority.readWithSerializationRetry(
                            readTool,
                            () -> {
                                authority.authorize(
                                        call.turnId(),
                                        call.tenantId(),
                                        call.communityId(),
                                        call.actorId());
                                authority.rememberFailedUnpaid(
                                        call.turnId(), call.stepNo(), attemptedUnpaid.get());
                                return null;
                            });
                throw new BusinessException(
                        "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "暂时无法读取业务数据");
            }
            recheck.executeWithoutResult(
                    tx -> {
                        var current =
                                authority.recheck(
                                        call.turnId(),
                                        call.tenantId(),
                                        call.communityId(),
                                        call.actorId());
                        catalog.validateAny(current.roles(), toolId, call.arguments());
                    });
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
        }
    }

    @ExceptionHandler(AssistantChatQuota.LimitExceeded.class)
    public ResponseEntity<ProblemDetail> limited(AssistantChatQuota.LimitExceeded error) {
        var detail = ProblemDetail.forStatusAndDetail(error.getStatus(), error.getMessage());
        detail.setTitle(error.getCode());
        detail.setType(java.net.URI.create("urn:problem:rate_limited"));
        detail.setProperty("code", error.getCode());
        return ResponseEntity.status(error.getStatus())
                .header("Retry-After", Long.toString(error.retryAfter()))
                .cacheControl(CacheControl.noStore())
                .body(detail);
    }

    private void validateTool(String toolId, Input call, LoopToolAuthority.Grant grant) {
        catalog.validateAny(grant.roles(), toolId, call.arguments());
        if (grant.fixedBillNos() != null && !StaffToolCatalog.TASKS.equals(toolId))
            throw StaffToolCatalog.invalid();
    }

    private Set<String> toolRoles(LoopToolAuthority.Grant grant, String toolId) {
        var roles = new LinkedHashSet<String>();
        for (String role : grant.roles()) if (catalog.permits(role, toolId)) roles.add(role);
        if (roles.isEmpty()) throw StaffToolCatalog.invalid();
        return Set.copyOf(roles);
    }

    private FinanceChatService.Filters unpaidFilters(Input call, LoopToolAuthority.Grant grant) {
        if (grant.retryUnpaidFilters() != null) return grant.retryUnpaidFilters();
        var a = call.arguments();
        var prior = grant.sourceFilters();
        boolean explicit = a.has("period");
        if (grant.saveSelection() && prior != null) {
            if (explicit && !prior.period().equals(a.get("period").textValue()))
                throw StaffToolCatalog.invalid();
            explicit = false;
        }
        if (!explicit && prior == null)
            throw new BusinessException(
                    "PERIOD_REQUIRED", HttpStatus.UNPROCESSABLE_ENTITY, "请说明物业费所属的账期");
        var month = YearMonth.parse(explicit ? a.get("period").textValue() : prior.period());
        LocalDate day = explicit ? grant.asOfDate() : prior.asOfDate();
        Integer days = explicit ? null : prior.minArrearsDays();
        if (a.has("minArrearsDays"))
            days =
                    a.get("minArrearsDays").intValue() == 0
                            ? null
                            : a.get("minArrearsDays").intValue();
        return new FinanceChatService.Filters(month.toString(), "PROPERTY_FEE", day, days);
    }

    private Reply unpaid(Input call, FinanceChatService.Filters effective, boolean saveSelection) {
        var data =
                bills.unpaid(
                        YearMonth.parse(effective.period()),
                        effective.asOfDate(),
                        effective.minArrearsDays());
        var total = data.totals();
        var numbers = data.items().stream().map(StaffLoopBillingQuery.BillLine::billNo).toList();
        if (saveSelection) {
            boolean complete =
                    !numbers.isEmpty()
                            && numbers.size() <= 20
                            && numbers.size() == total.bills()
                            && numbers.stream()
                                    .allMatch(n -> n != null && n.matches("[A-Z][0-9]{2}"))
                            && new HashSet<>(numbers).size() == numbers.size();
            authority.rememberUnpaid(
                    call.turnId(), call.stepNo(), effective, complete ? numbers : null);
            authority.rememberSelectionSize(call.turnId(), call.stepNo(), total.bills(), total.bills() > 0 && !complete);
        } else authority.rememberUnpaid(call.turnId(), call.stepNo(), effective);
        return new Reply(
                total.bills(),
                Map.of(
                        "filters",
                        effective,
                        "people",
                        total.people(),
                        "bills",
                        total.bills(),
                        "amount",
                        total.amount(),
                        "unassignedBills",
                        total.unassignedBills(),
                        "unassignedAmount",
                        total.unassignedAmount(),
                        "items",
                        data.items(),
                        "billNos",
                        data.items().stream()
                                .map(StaffLoopBillingQuery.BillLine::billNo)
                                .filter(Objects::nonNull)
                                .toList(),
                        "truncated",
                        total.bills() > data.items().size(),
                        "unpaidResult",
                        total));
    }

    private static final int MAX_ROWS = 20;
    private static final DateTimeFormatter INSTANT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private Reply audit(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        Instant to = a.has("to") ? parseInstant(a.get("to").textValue()) : clock.instant();
        Instant from =
                a.has("from") ? parseInstant(a.get("from").textValue()) : to.minus(24, ChronoUnit.HOURS);
        if (from.isAfter(to) || to.isAfter(from.plus(31, ChronoUnit.DAYS)))
            throw StaffToolCatalog.invalid();
        String domain = a.has("businessDomain") ? a.get("businessDomain").textValue() : null;
        String result = a.has("result") ? a.get("result").textValue() : null;
        var res =
                auditEvents.queryAuditForTool(
                        toolRoles(grant, StaffToolCatalog.AUDIT), call.actorId(), domain, result, from, to, 0, MAX_ROWS);
        var items =
                res.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                e ->
                                        Map.of(
                                                "occurredAt", e.occurredAt(),
                                                "businessDomain", e.businessDomain(),
                                                "action", e.action(),
                                                "result", e.result()))
                        .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("from", from);
        filters.put("to", to);
        filters.put("businessDomain", domain);
        filters.put("result", result);
        return new Reply(
                res.total(),
                Map.of(
                        "filters",
                        filters,
                        "total",
                        res.total(),
                        "items",
                        items,
                        "truncated",
                        res.total() > items.size()));
    }

    private Reply approvals(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String view = a.has("view") ? a.get("view").textValue() : "pending";
        String status = a.has("status") ? a.get("status").textValue() : null;
        LocalDate createdFrom =
                a.has("createdFrom") ? LocalDate.parse(a.get("createdFrom").textValue()) : null;
        LocalDate createdTo =
                a.has("createdTo") ? LocalDate.parse(a.get("createdTo").textValue()) : null;
        if (createdFrom != null && createdTo != null) {
            if (createdFrom.isAfter(createdTo) || createdTo.isAfter(createdFrom.plusDays(30)))
                throw StaffToolCatalog.invalid();
        } else if (createdFrom != null) {
            createdTo = createdFrom.plusDays(30);
        } else if (createdTo != null) {
            createdFrom = createdTo.minusDays(30);
        }
        var res =
                approvals.queryApprovalsForTool(
                        status, view, createdFrom, createdTo, 0, MAX_ROWS,
                        toolRoles(grant, StaffToolCatalog.APPROVAL), call.actorId());
        var items =
                res.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                r ->
                                        Map.of(
                                                "approvalRequestId", r.approvalRequestId(),
                                                "actionType", r.actionType(),
                                                "status", r.status(),
                                                "riskLevel", r.riskLevel(),
                                                "createdAt", r.createdAt()))
                        .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("view", view);
        filters.put("status", status);
        filters.put("createdFrom", createdFrom);
        filters.put("createdTo", createdTo);
        return new Reply(
                res.total(),
                Map.of(
                        "filters",
                        filters,
                        "total",
                        res.total(),
                        "items",
                        items,
                        "truncated",
                        res.total() > items.size()));
    }

    private Reply auditExceptionCases(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String status = a.has("status") ? a.get("status").textValue() : null;
        String assignment = a.has("assignment") ? a.get("assignment").textValue() : "all";
        var res =
                auditExceptions.queryCasesForTool(
                        toolRoles(grant, StaffToolCatalog.AUDIT_EXCEPTION), call.actorId(), status, assignment, 0, MAX_ROWS);
        var items =
                res.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                r -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("caseId", r.caseId());
                                    item.put("status", r.status());
                                    item.put("assigneeState", r.assigneeState());
                                    item.put("sourceOccurredAt", r.sourceOccurredAt());
                                    item.put("sourceBusinessDomain", r.sourceBusinessDomain());
                                    item.put("sourceAction", r.sourceAction());
                                    item.put("sourceResult", r.sourceResult());
                                    item.put("resolution", r.resolution());
                                    item.put("createdAt", r.createdAt());
                                    item.put("updatedAt", r.updatedAt());
                                    return item;
                                })
                        .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("status", status);
        filters.put("assignment", assignment);
        return new Reply(
                res.total(),
                Map.of(
                        "filters",
                        filters,
                        "total",
                        res.total(),
                        "items",
                        items,
                        "truncated",
                        res.total() > items.size()));
    }

    private Reply workOrderOverview(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String status = a.has("status") ? a.get("status").textValue() : null;
        String riskLevel = a.has("riskLevel") ? a.get("riskLevel").textValue() : null;
        var data = workOrders.queryWorkOrderOverview(
                toolRoles(grant, StaffToolCatalog.WORK_ORDER), call.actorId(), status, riskLevel);
        var items = data.items().stream()
                .limit(MAX_ROWS)
                .map(
                        i -> {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("workOrderNo", i.workOrderNo());
                            item.put("category", i.category());
                            item.put("status", i.status());
                            item.put("riskLevel", i.riskLevel());
                            item.put("cancelRequested", i.cancelRequested());
                            item.put("expectedCompletionAt", i.expectedCompletionAt());
                            item.put("createdAt", i.createdAt());
                            item.put("updatedAt", i.updatedAt());
                            item.put("assignmentState", i.assignmentState());
                            return item;
                        })
                .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("status", status);
        filters.put("riskLevel", riskLevel);
        return new Reply(
                data.total(),
                Map.of(
                        "filters",
                        filters,
                        "total",
                        data.total(),
                        "overdueCount",
                        data.overdueCount(),
                        "incompleteTimeFactCount",
                        data.incompleteTimeFactCount(),
                        "dailyCreatedTrend",
                        data.dailyCreatedTrend(),
                        "items",
                        items,
                        "truncated",
                        data.total() > items.size()));
    }

    private Reply conversationOverview(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String rawDate = a.has("statDate") ? a.get("statDate").textValue() : null;
        LocalDate statDate;
        try {
            statDate = rawDate == null ? null : LocalDate.parse(rawDate);
        } catch (java.time.format.DateTimeParseException invalid) {
            throw StaffToolCatalog.invalid();
        }
        String status = a.has("status") ? a.get("status").textValue() : null;
        String controlState = a.has("controlState") ? a.get("controlState").textValue() : null;
        var data = conversations.queryConversationOverview(
                toolRoles(grant, StaffToolCatalog.CONVERSATION), statDate, status, controlState);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("statDate", data.statDate());
        result.put("timeZone", data.timeZone());
        result.put("totalCount", data.totalCount());
        result.put("openCount", data.openCount());
        result.put("humanTakeoverCount", data.humanTakeoverCount());
        result.put("resolvedCount", data.resolvedCount());
        result.put("unansweredCount", data.unansweredCount());
        result.put("firstResponseMedianSeconds", data.firstResponseMedianSeconds());
        result.put("firstResponseSampleCount", data.firstResponseSampleCount());
        result.put("sourceCounts", data.sourceCounts());
        return new Reply(data.totalCount(), result);
    }

    private Reply billDetails(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String feeType = a.has("feeType") ? a.get("feeType").textValue() : null;
        String status = a.has("status") ? a.get("status").textValue() : null;
        LocalDate periodStart =
                a.has("periodStart") ? parseDate(a.get("periodStart").textValue()) : null;
        LocalDate periodEnd = a.has("periodEnd") ? parseDate(a.get("periodEnd").textValue()) : null;
        if ((periodStart == null) != (periodEnd == null)
                || (periodStart != null
                        && (periodEnd.isBefore(periodStart)
                                || ChronoUnit.DAYS.between(periodStart, periodEnd) > 31)))
            throw StaffToolCatalog.invalid();
        var data =
                billingDetails.queryBills(
                        toolRoles(grant, StaffToolCatalog.BILLS),
                        call.actorId(),
                        feeType,
                        status,
                        periodStart,
                        periodEnd);
        var items =
                data.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("billNo", row.billNo());
                                    item.put("feeType", row.feeType());
                                    item.put("periodStart", row.periodStart());
                                    item.put("periodEnd", row.periodEnd());
                                    item.put("amount", row.amount());
                                    item.put("paidAmount", row.paidAmount());
                                    item.put("unpaidAmount", row.unpaidAmount());
                                    item.put("dueDate", row.dueDate());
                                    item.put("status", row.status());
                                    return item;
                                })
                        .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("feeType", feeType);
        filters.put("status", status);
        filters.put("periodStart", periodStart);
        filters.put("periodEnd", periodEnd);
        return new Reply(
                data.total(),
                Map.of(
                        "filters",
                        filters,
                        "total",
                        data.total(),
                        "items",
                        items,
                        "truncated",
                        data.total() > items.size()));
    }

    private Reply arrears(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String feeType = a.has("feeType") ? a.get("feeType").textValue() : null;
        var data =
                billingDetails.queryArrears(
                        toolRoles(grant, StaffToolCatalog.ARREARS), call.actorId(), feeType);
        var items =
                data.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("billNo", row.billNo());
                                    item.put("feeType", row.feeType());
                                    item.put("dueDate", row.dueDate());
                                    item.put("unpaidAmount", row.unpaidAmount());
                                    item.put("arrearsDays", row.arrearsDays());
                                    return item;
                                })
                        .toList();
        var stages = data.stageCounts();
        Map<String, Object> stageCounts = new LinkedHashMap<>();
        stageCounts.put("days1To6", stages.days1To6());
        stageCounts.put("days7To14", stages.days7To14());
        stageCounts.put("days15To29", stages.days15To29());
        stageCounts.put("days30Plus", stages.days30Plus());
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("feeType", feeType);
        return new Reply(
                data.total(),
                Map.of(
                        "filters",
                        filters,
                        "asOfDate",
                        data.asOfDate(),
                        "total",
                        data.total(),
                        "stageCounts",
                        stageCounts,
                        "items",
                        items,
                        "truncated",
                        data.total() > items.size()));
    }

    private Reply chargeStandards(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        String feeType = a.has("feeType") ? a.get("feeType").textValue() : null;
        String status = a.has("status") ? a.get("status").textValue() : null;
        boolean includeHistory = a.has("includeHistory") && a.get("includeHistory").booleanValue();
        var data =
                billingDetails.queryChargeStandards(
                        toolRoles(grant, StaffToolCatalog.CHARGE_STANDARD),
                        call.actorId(),
                        feeType,
                        status,
                        includeHistory);
        var items =
                data.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("standardName", row.standardName());
                                    item.put("feeType", row.feeType());
                                    item.put("unitPrice", row.unitPrice());
                                    item.put("billingPeriod", row.billingPeriod());
                                    item.put("status", row.status());
                                    item.put("effectiveFrom", row.effectiveFrom());
                                    item.put("effectiveTo", row.effectiveTo());
                                    return item;
                                })
                        .toList();
        var history =
                data.history().stream()
                        .limit(10)
                        .map(
                                row -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("standardName", row.standardName());
                                    item.put("feeType", row.feeType());
                                    item.put("oldUnitPrice", row.oldUnitPrice());
                                    item.put("newUnitPrice", row.newUnitPrice());
                                    item.put("effectiveFrom", row.effectiveFrom());
                                    item.put("createdAt", row.createdAt());
                                    return item;
                                })
                        .toList();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("feeType", feeType);
        filters.put("status", status);
        filters.put("includeHistory", includeHistory);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filters", filters);
        result.put("total", data.total());
        result.put("items", items);
        result.put("history", history);
        result.put("historyTruncated", data.historyTruncated());
        result.put("truncated", data.total() > items.size());
        return new Reply(data.total(), result);
    }

    private Reply dashboardOverview(Input call, LoopToolAuthority.Grant grant) {
        var a = call.arguments();
        boolean includeActivity = a.has("includeActivity") && a.get("includeActivity").booleanValue();
        // Approval visibility follows the account's admitted role union on the page;
        // the catalog/port still require ROLE-001 before this branch is reachable.
        var data =
                dashboard.queryOverview(
                        Set.copyOf(grant.roles()),
                        call.actorId(),
                        includeActivity);
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("pendingWorkItems", data.metrics().pendingWorkItems());
        metrics.put("overdueWorkOrders", data.metrics().overdueWorkOrders());
        metrics.put("pendingApprovals", data.metrics().pendingApprovals());
        metrics.put("activeDisputes", data.metrics().activeDisputes());
        metrics.put("arrearsBillCount", data.metrics().arrearsBillCount());
        metrics.put("arrearsAmount", data.metrics().arrearsAmount());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("asOf", data.asOf());
        result.put("health", data.health());
        result.put("metrics", metrics);
        if (includeActivity) {
            result.put("activityAvailable", data.activityAvailable());
            result.put(
                    "activity",
                    data.activity().stream()
                            .limit(10)
                            .map(item -> Map.of("type", item.type(), "occurredAt", item.occurredAt()))
                            .toList());
        }
        return new Reply(1, result);
    }

    private Reply knowledgeSearch(Input call, LoopToolAuthority.Grant grant) {
        Set<String> permittedRoles = toolRoles(grant, StaffToolCatalog.KNOWLEDGE);
        var a = call.arguments();
        String keyword = a.get("keyword").textValue();
        int limit = a.has("limit") ? a.get("limit").intValue() : 5;
        String pageType = a.has("pageType") ? a.get("pageType").textValue() : null;
        // P018 Phase 3：检索范围只取自服务端可信上下文与库内活角色，并遵守小区级内部外发开关。
        var outcome = knowledge.searchPublishedForStaff(
                call.tenantId(), call.communityId(), permittedRoles, keyword, pageType, limit);
        var items =
                outcome.items().stream()
                        .limit(limit)
                        .map(
                                row -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("articleId", row.articleId());
                                    item.put("title", row.title());
                                    item.put("category", row.category());
                                    item.put("pageType", row.pageType());
                                    item.put("revisionNo", row.revisionNo());
                                    item.put("audiences", row.audiences());
                                    item.put("sectionHeading", row.sectionHeading());
                                    item.put("sectionAnchor", row.sectionAnchor());
                                    item.put("snippet", row.snippet());
                                    return item;
                                })
                        .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("keyword", keyword);
        if (pageType != null) {
            result.put("pageType", pageType);
        }
        result.put("total", items.size());
        result.put("internalWikiExcluded", outcome.internalWikiExcluded());
        result.put("items", items);
        return new Reply(items.size(), result);
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (java.time.format.DateTimeParseException invalid) {
            throw StaffToolCatalog.invalid();
        }
    }

    private static Instant parseInstant(String text) {
        try {
            return OffsetDateTime.parse(text, INSTANT).toInstant();
        } catch (java.time.format.DateTimeParseException invalid) {
            throw StaffToolCatalog.invalid();
        }
    }

    private Reply tasks(JsonNode a, List<String> fixed) {
        List<UUID> ids = null;
        if (a.has("billNos")) {
            List<String> nos = new ArrayList<>();
            a.get("billNos").forEach(n -> nos.add(n.textValue()));
            if (fixed != null
                    && (nos.size() != fixed.size()
                            || !new HashSet<>(nos).equals(new HashSet<>(fixed))))
                throw StaffToolCatalog.invalid();
            ids = bills.idsForNumbers(nos);
        } else if (fixed != null) {
            ids = bills.idsForNumbers(fixed);
        }
        var result = collections.list(ids, a.has("status") ? a.get("status").textValue() : null);
        var numbers =
                bills.numbers(
                        result.items().stream()
                                .map(StaffCollectionTaskQuery.Task::billId)
                                .distinct()
                                .toList());
        var lines =
                result.items().stream()
                        .map(
                                t ->
                                        new Task(
                                                numbers.get(t.billId()),
                                                t.status(),
                                                t.stage(),
                                                t.nextActionAt()))
                        .toList();
        return new Reply(
                result.total(),
                Map.of(
                        "items",
                        lines,
                        "total",
                        result.total(),
                        "truncated",
                        result.total() > lines.size()));
    }
}
