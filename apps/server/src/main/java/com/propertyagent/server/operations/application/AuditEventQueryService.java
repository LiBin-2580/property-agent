package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.StaffAuditQueryPort;
import com.propertyagent.server.operations.dto.AuditEventPage;
import com.propertyagent.server.operations.dto.AuditEventResponse;
import com.propertyagent.server.operations.dto.AuditEventStatisticsResponse;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.operations.repository.AuditEventMonthlyCountRow;
import com.propertyagent.server.operations.repository.AuditEventRepository.DashboardActivityRow;
import com.propertyagent.server.operations.repository.AuditEventRepository.DomainPredicate;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneId;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 审计事件查询服务（M8-5a/5b）。
 *
 * <p>角色域裁剪：
 * ROLE-001 Tenant 全部；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION；
 * ROLE-004 WORK_ORDER 且 actorId=本人或 subjectActorId=本人；多角色取并集。
 * SECURITY 域特殊规则：ROLE-001 可查全部；其他角色只可查 actorId=本人。
 * 错误 businessDomain 不得扩大权限。</p>
 */
@Service
public class AuditEventQueryService implements StaffAuditQueryPort {

    private static final ZoneId STATISTICS_ZONE = ZoneId.of("Asia/Shanghai");

    /** 工具白名单展开时覆盖的全部业务域（不含 SECURITY 的默认集合由排除项动态生成）。 */
    private static final List<String> ALL_DOMAINS =
            List.of(
                    AuditEventService.DOMAIN_IDENTITY,
                    AuditEventService.DOMAIN_PROPERTY,
                    AuditEventService.DOMAIN_CUSTOMER_SERVICE,
                    AuditEventService.DOMAIN_WORK_ORDER,
                    AuditEventService.DOMAIN_BILLING,
                    AuditEventService.DOMAIN_COLLECTION,
                    AuditEventService.DOMAIN_APPROVAL,
                    AuditEventService.DOMAIN_AGENT,
                    AuditEventService.DOMAIN_OPERATIONS,
                    AuditEventService.DOMAIN_SECURITY);

    private final AuditEventRepository auditEventRepository;
    private final Clock clock;

    public AuditEventQueryService(AuditEventRepository auditEventRepository, Clock clock) {
        this.auditEventRepository = auditEventRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AuditEventStatisticsResponse getStatistics() {
        Set<String> roles = getRoles();
        if (!roles.contains("ROLE-001")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "仅 ROLE-001 可查看审计统计");
        }

        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                    "缺少可信 Tenant 上下文");
        }

        Instant asOf = clock.instant();
        YearMonth currentMonth = YearMonth.from(asOf.atZone(STATISTICS_ZONE));
        YearMonth firstMonth = currentMonth.minusMonths(5);
        Instant monthlyWindowStart = firstMonth.atDay(1).atStartOfDay(STATISTICS_ZONE).toInstant();
        Instant anomalyWindowStart = asOf.minusSeconds(30L * 24 * 60 * 60);

        List<AuditEventMonthlyCountRow> rows = auditEventRepository.countMonthlyEvents(
                ctx.tenantId(), ctx.communityId(), monthlyWindowStart, asOf);
        long suspectedAnomalyAccountCount = auditEventRepository.countSuspectedAnomalyAccounts(
                ctx.tenantId(), ctx.communityId(), anomalyWindowStart, asOf);

        var rowCounts = rows.stream().collect(Collectors.toMap(
                row -> YearMonth.from(row.getMonth()), AuditEventMonthlyCountRow::getEventCount));
        List<AuditEventStatisticsResponse.MonthlyEventCount> monthlyCounts = new ArrayList<>(6);
        for (int i = 0; i < 6; i++) {
            YearMonth month = firstMonth.plusMonths(i);
            monthlyCounts.add(new AuditEventStatisticsResponse.MonthlyEventCount(
                    month.toString(), rowCounts.getOrDefault(month, 0L), month.equals(currentMonth)));
        }

        return new AuditEventStatisticsResponse(asOf, "Asia/Shanghai", monthlyCounts,
                suspectedAnomalyAccountCount, anomalyWindowStart);
    }

    @Transactional(readOnly = true)
    public AuditEventPage list(String businessDomain, String actorType, String actorId,
                                String action, String objectType, UUID objectId,
                                String result, String riskLevel, String correlationId,
                                Instant from, Instant to,
                                long offset, int limit) {
        TenantContext ctx = TenantContext.current();
        return list(businessDomain, actorType, actorId, action, objectType, objectId,
                result, riskLevel, correlationId, from, to, offset, limit,
                getRoles(), ctx == null ? null : ctx.operatorId(), Set.of());
    }

    /**
     * 显式角色/操作者入参版（D8）：工具分支经 HMAC 认证没有员工会话，必须由调用方传入
     * 等价于管理页可见范围的角色与操作者；HTTP 页面路径仍走上面的 {@link #list} 语义不变。
     * {@code excludedDomains} 用于工具白名单裁剪（Phase 1 排除 SECURITY）。
     */
    @Transactional(readOnly = true)
    public AuditEventPage list(String businessDomain, String actorType, String actorId,
                                String action, String objectType, UUID objectId,
                                String result, String riskLevel, String correlationId,
                                Instant from, Instant to,
                                long offset, int limit,
                                Set<String> roles, UUID operatorId, Set<String> excludedDomains) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return new AuditEventPage(offset, limit, 0, List.of());
        }

        boolean isAdmin = roles.contains("ROLE-001");
        UUID effectiveOperator = operatorId != null ? operatorId : ctx.operatorId();
        String operatorIdStr = effectiveOperator != null ? effectiveOperator.toString() : null;

        // 0. 被工具排除的域即使显式请求也 fail-closed（空结果）
        if (businessDomain != null && excludedDomains.contains(businessDomain)) {
            return new AuditEventPage(offset, limit, 0, List.of());
        }

        // 1. 域访问校验（非法域 → 空结果）
        if (businessDomain != null && !AuditEventService.DOMAIN_SECURITY.equals(businessDomain)) {
            Set<String> allowedDomains = resolveAllowedDomains(roles);
            if (allowedDomains != null && !allowedDomains.contains(businessDomain)) {
                return new AuditEventPage(offset, limit, 0, List.of());
            }
        }

        // 2. SECURITY 域特殊规则：非管理员只允许 actorId=本人
        if (!isAdmin && AuditEventService.DOMAIN_SECURITY.equals(businessDomain)) {
            if (actorId != null && !actorId.equals(operatorIdStr)) {
                return new AuditEventPage(offset, limit, 0, List.of());
            }
            actorId = operatorIdStr;
        }

        // 3. WORK_ORDER 域特殊规则：非管理员只允许 actorId=本人或 subjectActorId=本人
        if (!isAdmin && AuditEventService.DOMAIN_WORK_ORDER.equals(businessDomain)) {
            if (actorId != null && !actorId.equals(operatorIdStr)) {
                return new AuditEventPage(offset, limit, 0, List.of());
            }
            // actorId=null → 通过 DomainPredicate 在 SQL 中过滤归属
        }

        // 4. 解析全局 actorId 过滤（用户请求参数，独立于权限谓词）
        UUID globalActorId = null;
        if (actorId != null) {
            try {
                globalActorId = UUID.fromString(actorId);
            } catch (IllegalArgumentException ignored) {
                // 非法 UUID，不添加过滤
            }
        }

        // 5. 构建域谓词（权限条件在 SQL 中表达）
        List<DomainPredicate> predicates = buildDomainPredicates(
                isAdmin, roles, businessDomain, effectiveOperator, excludedDomains);

        List<AuditEvent> items = auditEventRepository.listByDomainPredicates(
                ctx.tenantId(), predicates, actorType, globalActorId, action,
                objectType, objectId, result, riskLevel, correlationId,
                from, to, offset, limit);
        long total = auditEventRepository.countByDomainPredicates(
                ctx.tenantId(), predicates, actorType, globalActorId, action,
                objectType, objectId, result, riskLevel, correlationId,
                from, to);

        List<AuditEventResponse> responses = items.stream()
                .map(AuditEventResponse::fromEntity)
                .toList();
        return new AuditEventPage(offset, limit, total, responses);
    }

    /**
     * 工具专用入口（P017-T05）：仅白名单字段，排除 SECURITY，最多 {@code limit} 条。
     * 复用 {@link #list} 的同一套 SQL 与谓词，不写新全量查询。
     */
    @Transactional(readOnly = true)
    public AuditEventPage listForTool(Set<String> roles, UUID operatorId, String businessDomain,
                                      String result, Instant from, Instant to,
                                      long offset, int limit) {
        return list(businessDomain, null, null, null, null, null,
                result, null, null, from, to, offset, limit,
                roles, operatorId, Set.of(AuditEventService.DOMAIN_SECURITY));
    }

    @Override
    @Transactional(readOnly = true)
    public StaffAuditQueryPort.Result queryAuditForTool(
            Set<String> roles, UUID operatorId, String businessDomain,
            String result, Instant from, Instant to,
            long offset, int limit) {
        var page = listForTool(roles, operatorId, businessDomain, result, from, to, offset, limit);
        var items = page.items().stream()
                .map(e -> new StaffAuditQueryPort.Item(
                        e.occurredAt(), e.businessDomain(), e.action(), e.result()))
                .toList();
        return new StaffAuditQueryPort.Result(page.total(), items);
    }

    List<DashboardActivityRow> listDashboardActivity(TenantContext context, Instant from, Instant asOf) {
        return listDashboardActivity(context, getRoles(), from, asOf);
    }

    /** 供内部看板工具显式传入角色，不依赖 SecurityContext。 */
    List<DashboardActivityRow> listDashboardActivity(
            TenantContext context, Set<String> roles, Instant from, Instant asOf) {
        var predicates = buildDomainPredicates(
                roles.contains("ROLE-001"), roles, null, context.operatorId(), Set.of());
        return auditEventRepository.selectDashboardActivity(
                context.tenantId(), context.communityId(), predicates, from, asOf);
    }

    @Transactional(readOnly = true)
    public AuditEventResponse getEvent(UUID eventId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "审计事件不存在或不属于当前 Tenant");
        }

        AuditEvent event = auditEventRepository.findById(ctx.tenantId(), eventId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "审计事件不存在或不属于当前 Tenant"));

        Set<String> roles = getRoles();
        boolean isAdmin = roles.contains("ROLE-001");
        String operatorIdStr = ctx.operatorId() != null ? ctx.operatorId().toString() : null;

        // 管理员放行
        if (isAdmin) {
            return AuditEventResponse.fromEntity(event);
        }

        // 非管理员域访问校验
        if (!AuditEventService.DOMAIN_SECURITY.equals(event.getBusinessDomain())) {
            Set<String> allowedDomains = resolveAllowedDomains(roles);
            if (allowedDomains != null && !allowedDomains.contains(event.getBusinessDomain())) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "审计事件不存在或不属于当前 Tenant");
            }
        }

        // SECURITY 域：非管理员只允许 actorId=本人
        if (AuditEventService.DOMAIN_SECURITY.equals(event.getBusinessDomain())) {
            if (!operatorIdStr.equals(event.getActorId() != null ? event.getActorId().toString() : null)) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "审计事件不存在或不属于当前 Tenant");
            }
        }

        // WORK_ORDER 域：非管理员只允许 actorId=本人或 subjectActorId=本人
        if (AuditEventService.DOMAIN_WORK_ORDER.equals(event.getBusinessDomain())) {
            boolean isActor = operatorIdStr.equals(event.getActorId() != null ? event.getActorId().toString() : null);
            boolean isSubject = operatorIdStr.equals(event.getSubjectActorId() != null ? event.getSubjectActorId().toString() : null);
            if (!isActor && !isSubject) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "审计事件不存在或不属于当前 Tenant");
            }
        }

        return AuditEventResponse.fromEntity(event);
    }

    /**
     * 构建域谓词列表，所有权限条件在 SQL WHERE 中表达。
     */
    private List<DomainPredicate> buildDomainPredicates(
            boolean isAdmin, Set<String> roles,
            String businessDomain, UUID operatorId, Set<String> excludedDomains) {

        // 管理员：无额外约束，但显式 businessDomain 仍需过滤
        if (isAdmin) {
            if (businessDomain != null) {
                return List.of(DomainPredicate.of(businessDomain));
            }
            // 工具白名单（如排除 SECURITY）需把域显式展开；无排除时维持全域空谓词语义。
            if (excludedDomains.isEmpty()) {
                return List.of();
            }
            List<DomainPredicate> predicates = new ArrayList<>();
            for (String domain : ALL_DOMAINS) {
                if (!excludedDomains.contains(domain)) predicates.add(DomainPredicate.of(domain));
            }
            return predicates;
        }

        List<DomainPredicate> predicates = new ArrayList<>();

        if (businessDomain != null) {
            // 指定域查询
            if (AuditEventService.DOMAIN_WORK_ORDER.equals(businessDomain)) {
                predicates.add(DomainPredicate.withActorOrSubject(AuditEventService.DOMAIN_WORK_ORDER, operatorId));
            } else if (AuditEventService.DOMAIN_SECURITY.equals(businessDomain)) {
                predicates.add(DomainPredicate.withActor(AuditEventService.DOMAIN_SECURITY, operatorId));
            } else {
                predicates.add(DomainPredicate.of(businessDomain));
            }
        } else {
            // 默认列表：角色域 + 自己的 SECURITY + ROLE-004 归属过滤
            Set<String> roleDomains = resolveAllowedDomains(roles);
            if (roleDomains != null) {
                for (String domain : roleDomains) {
                    if (AuditEventService.DOMAIN_WORK_ORDER.equals(domain)) {
                        predicates.add(DomainPredicate.withActorOrSubject(domain, operatorId));
                    } else {
                        predicates.add(DomainPredicate.of(domain));
                    }
                }
            }
            if (!excludedDomains.contains(AuditEventService.DOMAIN_SECURITY)) {
                predicates.add(DomainPredicate.withActor(AuditEventService.DOMAIN_SECURITY, operatorId));
            }
        }

        return predicates;
    }

    private static Set<String> getRoles() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    /**
     * 角色 → 允许的业务域集合。null = 全域（ROLE-001）。
     */
    static Set<String> resolveAllowedDomains(Set<String> roles) {
        if (roles.contains("ROLE-001")) return null;
        Set<String> domains = new HashSet<>();
        if (roles.contains("ROLE-002")) domains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        if (roles.contains("ROLE-003")) {
            domains.add(AuditEventService.DOMAIN_BILLING);
            domains.add(AuditEventService.DOMAIN_COLLECTION);
        }
        if (roles.contains("ROLE-004")) domains.add(AuditEventService.DOMAIN_WORK_ORDER);
        if (domains.isEmpty()) return Set.of();
        return domains;
    }
}
