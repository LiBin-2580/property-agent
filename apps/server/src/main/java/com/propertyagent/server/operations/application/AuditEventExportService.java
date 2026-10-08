package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.dto.AuditEventExportRequest;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuditEventExportService {

    private static final int MAX_ROWS = 10_000;
    private static final Duration MAX_RANGE = Duration.ofHours(31L * 24);

    private final AuditEventRepository repository;
    private final AuditEventService auditEventService;
    private final AuditEventCsvEncoder csvEncoder;
    private final Clock clock;

    public AuditEventExportService(AuditEventRepository repository,
                                  AuditEventService auditEventService,
                                  AuditEventCsvEncoder csvEncoder,
                                  Clock clock) {
        this.repository = repository;
        this.auditEventService = auditEventService;
        this.csvEncoder = csvEncoder;
        this.clock = clock;
    }

    public byte[] export(AuditEventExportRequest request) {
        Instant asOf = clock.instant();
        UUID requestId = UUID.randomUUID();
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                    "缺少可信内部账号上下文");
        }
        requireAdmin();

        byte[] csv = null;
        RuntimeException failure = null;
        String result = AuditEventService.RESULT_SUCCESS;
        Integer rowCount = null;

        try {
            TimeRange range = validateRange(request, asOf);
            Instant effectiveTo = range.to().isBefore(asOf) ? range.to() : asOf;
            UUID objectId = parseUuid(request.objectId());
            UUID actorId = parseUuid(request.actorId());
            List<AuditEvent> rows = repository.selectExportRows(
                    context.tenantId(), context.communityId(), range.from(), effectiveTo,
                    request.businessDomain(), request.objectType(), objectId,
                    request.actorType(), actorId, request.action(), request.riskLevel(),
                    request.result(), request.correlationId());
            if (rows.size() > MAX_ROWS) {
                rowCount = MAX_ROWS + 1;
                throw new BusinessException("EXPORT_LIMIT_EXCEEDED", HttpStatus.UNPROCESSABLE_ENTITY,
                        "匹配事件超过 10,000 条，请缩小时间范围或增加筛选条件");
            }
            rowCount = rows.size();
            csv = csvEncoder.encode(rows);
        } catch (BusinessException exception) {
            failure = exception;
            result = exception.getStatus().is4xxClientError()
                    ? AuditEventService.RESULT_REJECTED : AuditEventService.RESULT_FAILURE;
        } catch (RuntimeException exception) {
            failure = exception;
            result = AuditEventService.RESULT_FAILURE;
        }

        try {
            auditEventService.appendIsolated(createAuditEvent(
                    context, request, asOf, requestId, result, rowCount));
        } catch (RuntimeException auditFailure) {
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "导出审计写入失败，未生成文件");
        }

        if (failure != null) {
            if (failure instanceof BusinessException businessException) {
                throw businessException;
            }
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "审计事件查询或 CSV 编码失败");
        }
        return csv;
    }

    private static TimeRange validateRange(AuditEventExportRequest request, Instant asOf) {
        Instant from = parseTimestamp(request == null ? null : request.from());
        Instant to = parseTimestamp(request == null ? null : request.to());
        if (from == null || to == null || !from.isBefore(to)
                || Duration.between(from, to).compareTo(MAX_RANGE) > 0
                || !from.isBefore(asOf)) {
            throw new BusinessException("INVALID_EXPORT_RANGE", HttpStatus.BAD_REQUEST,
                    "导出时间范围无效：起点必须早于终点和当前时间，且范围不超过 31 天");
        }
        return new TimeRange(from, to);
    }

    private static Instant parseTimestamp(String value) {
        if (value == null) return null;
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException exception) {
            throw new BusinessException("INVALID_EXPORT_RANGE", HttpStatus.BAD_REQUEST,
                    "导出时间必须使用带时区的 ISO 8601 格式");
        }
    }

    private static UUID parseUuid(String value) {
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "actorId 或 objectId 必须为有效 UUID");
        }
    }

    private static void requireAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> roles = authentication == null ? Set.of() : authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        if (!roles.contains("ROLE-001")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅 ROLE-001 可导出审计事件");
        }
    }

    private static OperationsEvent createAuditEvent(TenantContext context,
                                                    AuditEventExportRequest request,
                                                    Instant asOf,
                                                    UUID requestId,
                                                    String result,
                                                    Integer rowCount) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("from", request == null ? null : request.from());
        summary.put("to", request == null ? null : request.to());
        summary.put("filterFields", filterFields(request));
        summary.put("result", result);
        summary.put("rowCount", rowCount);
        return new OperationsEvent(eventId, context.tenantId(), context.communityId(), asOf,
                AuditEvent.DOMAIN_OPERATIONS, AuditEvent.ACTOR_STAFF, context.operatorId(), null,
                null, "AUDIT_EVENTS_EXPORTED", null, "audit_event_export", eventId,
                null, null, result, null, requestId.toString(), summary);
    }

    private static List<String> filterFields(AuditEventExportRequest request) {
        if (request == null) return List.of();
        List<String> fields = new ArrayList<>();
        if (request.businessDomain() != null) fields.add("businessDomain");
        if (request.objectType() != null) fields.add("objectType");
        if (request.objectId() != null) fields.add("objectId");
        if (request.actorType() != null) fields.add("actorType");
        if (request.actorId() != null) fields.add("actorId");
        if (request.action() != null) fields.add("action");
        if (request.riskLevel() != null) fields.add("riskLevel");
        if (request.result() != null) fields.add("result");
        if (request.correlationId() != null) fields.add("correlationId");
        return List.copyOf(fields);
    }

    private record TimeRange(Instant from, Instant to) {
    }
}
