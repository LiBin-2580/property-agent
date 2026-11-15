package com.propertyagent.server.staffassistant;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.StaffReadToolSource;
import com.propertyagent.server.shared.StaffReadToolSource.Section;
import com.propertyagent.server.shared.StaffReadToolSource.Tool;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
class StaffAssistantService {
    private static final Logger log = LoggerFactory.getLogger(StaffAssistantService.class);
    private static final Set<String> STAFF_ROLES = Set.of("ROLE-001", "ROLE-002", "ROLE-003");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String RETRY = "这次查询暂时不可用，请重试。";
    private final Map<String, Registration> registrations;
    private final StaffAssistantPlanner planner;
    private final AuditEventService audit;

    StaffAssistantService(List<StaffReadToolSource> sources, StaffAssistantPlanner planner, AuditEventService audit) {
        registrations = new LinkedHashMap<>();
        for (StaffReadToolSource source : sources) {
            for (Tool tool : source.tools()) {
                if (registrations.putIfAbsent(tool.name(), new Registration(tool, source)) != null) {
                    throw new IllegalStateException("Duplicate staff tool: " + tool.name());
                }
            }
        }
        this.planner = planner;
        this.audit = audit;
    }

    StaffAssistantResult query(StaffAssistantController.Query request, Authentication auth) {
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null || auth == null) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "需要员工账号");
        }
        Set<String> roles = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        if (roles.stream().noneMatch(STAFF_ROLES::contains)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "需要员工账号");
        }
        UUID trace = UUID.randomUUID();
        Instant now = Instant.now();
        if (request.expectedActorId() != null && !context.operatorId().equals(request.expectedActorId())) {
            return response("FORBIDDEN", "当前会话已切换，请重新提问。", null, now, trace, List.of(), List.of());
        }
        StaffAssistantController.Anchor previous;
        try {
            previous = validateAnchor(request.previous(), roles);
        } catch (IllegalArgumentException ex) {
            return response("CLARIFY", "请重新说明要查什么，原筛选条件已失效。", null, now, trace, List.of(), List.of());
        }

        List<StaffAssistantPlanner.Invocation> invocations;
        int page = request.page() == null ? 1 : request.page();
        if (Boolean.TRUE.equals(request.replay()) || request.page() != null) {
            if (previous == null) {
                return response("FORBIDDEN", "当前账号无法重新查看这项查询。", null, now, trace, List.of(), List.of());
            }
            invocations = List.of(new StaffAssistantPlanner.Invocation(previous.tool(), previous.filters()));
        } else {
            List<Tool> allowed = registrations.values().stream().map(Registration::tool)
                    .filter(tool -> permitted(tool, roles)).toList();
            StaffAssistantPlanner.Plan plan;
            try {
                plan = planner.plan(trace.toString(), request.message().strip(), allowed, previous, LocalDate.now(SHANGHAI));
            } catch (RestClientException ex) {
                log.warn("staff_assistant_planner_unavailable traceId={} type={}", trace, ex.getClass().getSimpleName());
                return response("UNAVAILABLE", RETRY, previous, now, trace, List.of(), List.of());
            }
            if (plan == null || plan.status() == null) {
                return response("UNAVAILABLE", RETRY, previous, now, trace, List.of(), List.of());
            }
            switch (plan.status()) {
                case "CLARIFY":
                    return response("CLARIFY", plan.message() == null ? "请补充账期、房屋或记录编号等筛选条件。" : plan.message(),
                            previous, now, trace, List.of(), List.of());
                case "UNSUPPORTED":
                    return response("UNSUPPORTED", "这项请求超出当前账号可用的查询范围。请试试当前页面的查询示例。",
                            previous, now, trace, List.of(), List.of());
                case "FORBIDDEN":
                    return response("FORBIDDEN", "当前账号无权查看这项数据。", previous, now, trace, List.of(), List.of());
                case "QUERY":
                    invocations = plan.calls();
                    break;
                default:
                    return response("UNAVAILABLE", RETRY, previous, now, trace, List.of(), List.of());
            }
        }
        if (invocations == null || invocations.isEmpty() || invocations.size() > 2) {
            return response("UNAVAILABLE", RETRY, previous, now, trace, List.of(), List.of());
        }

        List<Section> sections = new ArrayList<>();
        List<StaffAssistantResult.Call> calls = new ArrayList<>();
        Execution primary = null;
        for (var invocation : invocations) {
            Execution executed = execute(invocation, page, roles, context, trace);
            calls.add(executed.call());
            sections.addAll(executed.sections());
            if (primary == null || displayPriority(executed) > displayPriority(primary)) {
                primary = executed;
            }
            if ("RESULT".equals(executed.call().status())) {
                sections.addAll(linkedBillTasks(invocation, executed, roles, context, trace, calls));
            }
        }
        String message = primary.message();
        if ("RESULT".equals(primary.call().status())
                && calls.stream().anyMatch(call -> !"RESULT".equals(call.status()) && !"EMPTY".equals(call.status()))) {
            message = "部分查询已返回结果，请查看其他工具的状态。";
        }
        return response(primary.call().status(), message, primary.anchor(), now, trace, sections, calls);
    }

    private static int displayPriority(Execution executed) {
        return switch (executed.call().status()) {
            case "RESULT" -> 2;
            case "EMPTY" -> 0;
            default -> 1;
        };
    }

    private List<Section> linkedBillTasks(StaffAssistantPlanner.Invocation invocation, Execution executed,
                                         Set<String> roles, TenantContext context, UUID trace,
                                         List<StaffAssistantResult.Call> calls) {
        if (!"bill_with_collection".equals(invocation.tool()) || executed.sections().isEmpty()) {
            return List.of();
        }
        String billId = executed.sections().get(0).rows().stream().findFirst()
                .map(StaffReadToolSource.Row::recordId).orElse(null);
        if (billId == null) {
            return List.of();
        }
        Execution linked = execute(new StaffAssistantPlanner.Invocation(
                "collection_tasks_for_bill", Map.of("billId", billId)), 1, roles, context, trace);
        calls.add(linked.call());
        return linked.sections();
    }

    private Execution execute(StaffAssistantPlanner.Invocation invocation, int page, Set<String> roles,
                              TenantContext context, UUID trace) {
        String name = invocation == null ? null : invocation.tool();
        Registration registration = name == null ? null : registrations.get(name);
        Instant callTime = Instant.now();
        if (registration == null || !permitted(registration.tool(), roles)) {
            String denied = registration == null ? "UNREGISTERED" : name;
            return withAudit(context, trace,
                    execution(denied, callTime, "FORBIDDEN", "当前账号无权查看这项数据。", null, List.of()));
        }
        StaffAssistantController.Anchor anchor = null;
        Execution executed;
        try {
            Map<String, Object> filters = validateFilters(registration.tool(), invocation.filters());
            anchor = new StaffAssistantController.Anchor(name, filters);
            List<Section> sections = registration.source().execute(name, filters, page).stream()
                    .map(section -> section.anchored(name, filters)).toList();
            boolean found = sections.stream().anyMatch(section -> !section.rows().isEmpty());
            executed = execution(name, callTime, found ? "RESULT" : "EMPTY",
                    found ? resultMessage(name, roles) : "未查询到符合条件的记录。", anchor, sections);
        } catch (IllegalArgumentException ex) {
            executed = execution(name, callTime, "CLARIFY", "请补充或修正查询条件。", anchor, List.of());
        } catch (BusinessException ex) {
            executed = switch (ex.getStatus()) {
                case FORBIDDEN, UNAUTHORIZED -> execution(name, callTime, "FORBIDDEN", "当前账号无权查看这项数据。", null, List.of());
                case NOT_FOUND -> execution(name, callTime, "EMPTY", "未找到该记录。", anchor, List.of());
                case BAD_REQUEST, UNPROCESSABLE_ENTITY ->
                        execution(name, callTime, "CLARIFY", ex.getMessage(), anchor, List.of());
                default -> execution(name, callTime, "UNAVAILABLE", RETRY, anchor, List.of());
            };
        } catch (RuntimeException ex) {
            log.warn("staff_assistant_tool_unavailable traceId={} tool={} type={}", trace, name, ex.getClass().getSimpleName());
            executed = execution(name, callTime, "UNAVAILABLE", RETRY, anchor, List.of());
        }
        return withAudit(context, trace, executed);
    }

    private StaffAssistantController.Anchor validateAnchor(StaffAssistantController.Anchor anchor, Set<String> roles) {
        if (anchor == null) {
            return null;
        }
        Registration registration = registrations.get(anchor.tool());
        if (registration == null || !permitted(registration.tool(), roles)) {
            return null;
        }
        return new StaffAssistantController.Anchor(anchor.tool(), validateFilters(registration.tool(), anchor.filters()));
    }

    private static boolean permitted(Tool tool, Set<String> roles) {
        return tool.roles().stream().anyMatch(roles::contains);
    }

    private static String resultMessage(String tool, Set<String> roles) {
        return switch (tool) {
            case "bill_detail", "bill_with_collection" -> roles.contains("ROLE-003")
                    ? "可在账单页面核对应收和已有缴费记录，再按原流程办理。"
                    : "可到账单页面查看账单和已有缴费记录。";
            case "collection_tasks", "collection_task_detail", "collection_tasks_for_bill" ->
                    "可到催缴管理核对当前任务状态，再按业务流程处理。";
            case "work_orders", "work_order_detail" ->
                    "可打开工单详情核对状态、人员和处理进度，再按工单流程办理。";
            case "approval_requests" -> "可打开审批队列核对事项和状态。";
            default -> "查询完成。";
        };
    }

    private static Map<String, Object> validateFilters(Tool tool, Map<String, Object> raw) {
        if (raw == null) {
            return Map.of();
        }
        Map<String, Object> validated = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (!tool.filters().containsKey(key)) {
                throw new IllegalArgumentException("Unknown tool filter");
            }
            if (value instanceof String text) {
                if (text.isBlank() || text.length() > 250 || text.chars().anyMatch(Character::isISOControl)) {
                    throw new IllegalArgumentException("Invalid filter text");
                }
                validated.put(key, text.strip());
            } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
                validated.put(key, value);
            } else {
                throw new IllegalArgumentException("Invalid tool filter type");
            }
        });
        return Map.copyOf(validated);
    }

    private Execution withAudit(TenantContext ctx, UUID trace, Execution executed) {
        var call = executed.call();
        String status = call.status();
        String outcome = switch (status) {
            case "RESULT", "EMPTY" -> AuditEventService.RESULT_SUCCESS;
            case "FORBIDDEN", "CLARIFY" -> AuditEventService.RESULT_REJECTED;
            default -> AuditEventService.RESULT_FAILURE;
        };
        try {
            audit.appendIsolated(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), call.calledAt(),
                    AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_STAFF, ctx.operatorId(), null, null,
                    "STAFF_ASSISTANT_QUERY", null, "staff_assistant_query", trace, null, null, outcome, null,
                    trace.toString(), Map.of("tool", call.tool(), "status", status)));
            return executed;
        } catch (RuntimeException ex) {
            log.warn("staff_assistant_audit_unavailable traceId={} tool={} type={}", trace, call.tool(),
                    ex.getClass().getSimpleName());
            return execution(call.tool(), call.calledAt(), "UNAVAILABLE", RETRY, executed.anchor(), List.of());
        }
    }

    private static Execution execution(String name, Instant at, String status, String message,
                                       StaffAssistantController.Anchor anchor, List<Section> sections) {
        return new Execution(new StaffAssistantResult.Call(name, status, at), message, anchor, sections);
    }

    private static StaffAssistantResult response(String status, String message, StaffAssistantController.Anchor anchor,
                                                 Instant now, UUID trace, List<Section> sections,
                                                 List<StaffAssistantResult.Call> calls) {
        String tool = anchor == null ? null : anchor.tool();
        Map<String, Object> filters = anchor == null ? null : anchor.filters();
        return new StaffAssistantResult(status, message, tool, filters, filters, now, trace.toString(), sections, calls);
    }

    private record Registration(Tool tool, StaffReadToolSource source) {}
    private record Execution(StaffAssistantResult.Call call, String message,
                             StaffAssistantController.Anchor anchor, List<Section> sections) {}
}
