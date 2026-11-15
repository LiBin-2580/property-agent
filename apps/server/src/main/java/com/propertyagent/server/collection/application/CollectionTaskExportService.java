package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskExportRow;
import com.propertyagent.server.collection.dto.CollectionDtos.CollectionTaskExportRequest;
import com.propertyagent.server.collection.repository.CollectionTaskSearchRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 28 催缴数据导出（FR-COL-015，仅 ROLE-003）。
 *
 * <p>复用 C10 审计导出语义：可信双域 + FORCE RLS 只读检索单条有界 SQL 物化完整匹配集
 * （LIMIT 10001），超过 10,000 行整批 422；CSV 编码成功且操作审计在独立事务提交后才返回文件，
 * 审计失败返回 500 且零文件字节；服务端不留存副本。</p>
 */
@Service
public class CollectionTaskExportService {

    private static final Logger log = LoggerFactory.getLogger(CollectionTaskExportService.class);

    private static final int MAX_ROWS = 10_000;
    private static final long MAX_RANGE_DAYS = 30; // 含两端共 31 个上海自然日
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Set<String> EXPORTABLE_STATUSES =
            Set.of("ACTIVE", "PAUSED", "COMPLETED", "CANCELLED");
    private static final Set<Integer> EXPORTABLE_STAGES = Set.of(0, 1, 7, 15, 30);
    private static final DateTimeFormatter FILENAME_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(SHANGHAI);

    private final CollectionTaskSearchRepository searchRepository;
    private final AuditEventService auditEventService;
    private final CollectionTaskCsvEncoder csvEncoder;
    private final Clock clock;

    public CollectionTaskExportService(CollectionTaskSearchRepository searchRepository,
                                       AuditEventService auditEventService,
                                       CollectionTaskCsvEncoder csvEncoder,
                                       Clock clock) {
        this.searchRepository = searchRepository;
        this.auditEventService = auditEventService;
        this.csvEncoder = csvEncoder;
        this.clock = clock;
    }

    /** 导出结果：完整 CSV 字节与下载文件名；仅在审计提交后由控制器写出。 */
    public record ExportFile(byte[] csv, String filename) {
    }

    /**
     * 只读 REPEATABLE_READ 快照（ADR-023 同款约束）：configureScope 的 set_config 为事务级，
     * 必须与导出 SELECT 处于同一事务，否则 FORCE RLS 上下文失效导致 0 行。
     * 审计写入走 appendIsolated 的独立新事务，不受本事务回滚影响。
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportFile export(CollectionTaskExportRequest request) {
        Instant asOf = clock.instant();
        UUID requestId = UUID.randomUUID();
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                    "缺少可信内部账号上下文");
        }
        requireFinancialRole();

        byte[] csv = null;
        String filename = null;
        RuntimeException failure = null;
        String result = AuditEventService.RESULT_SUCCESS;
        Integer rowCount = null;

        try {
            LocalDate[] range = validateRange(request, asOf);
            String status = validateStatus(request == null ? null : request.status());
            Integer stage = validateStage(request == null ? null : request.stage());
            Instant createdFrom = range[0].atStartOfDay(SHANGHAI).toInstant();
            Instant createdUntil = range[1].plusDays(1).atStartOfDay(SHANGHAI).toInstant();
            List<CollectionTaskExportRow> rows = searchRepository.exportRows(
                    context, status, stage, createdFrom, createdUntil);
            if (rows.size() > MAX_ROWS) {
                rowCount = MAX_ROWS + 1;
                throw new BusinessException("EXPORT_LIMIT_EXCEEDED", HttpStatus.UNPROCESSABLE_ENTITY,
                        "匹配任务超过 10,000 条，请缩小日期范围或增加筛选条件");
            }
            rowCount = rows.size();
            filename = "collection-tasks-" + FILENAME_FORMAT.format(asOf) + ".csv";
            csv = csvEncoder.encode(rows);
        } catch (BusinessException exception) {
            failure = exception;
            result = exception.getStatus().is4xxClientError()
                    ? AuditEventService.RESULT_REJECTED : AuditEventService.RESULT_FAILURE;
        } catch (RuntimeException exception) {
            failure = exception;
            result = AuditEventService.RESULT_FAILURE;
            log.error("催缴数据导出查询或编码失败 requestId={}", requestId, exception);
        }

        try {
            auditEventService.appendIsolated(createAuditEvent(
                    context, request, asOf, requestId, result, rowCount));
        } catch (RuntimeException auditFailure) {
            log.error("催缴数据导出审计写入失败 requestId={} result={}", requestId, result, auditFailure);
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "导出审计写入失败，未生成文件");
        }

        if (failure != null) {
            if (failure instanceof BusinessException businessException) {
                throw businessException;
            }
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "催缴任务查询或 CSV 编码失败");
        }
        return new ExportFile(csv, filename);
    }

    /** 返回 [from, to]（上海自然日，含两端），跨度不超过 31 天且不晚于上海当日。 */
    private static LocalDate[] validateRange(CollectionTaskExportRequest request, Instant asOf) {
        LocalDate today = LocalDate.ofInstant(asOf, SHANGHAI);
        LocalDate from = request == null ? null : request.createdFrom();
        LocalDate to = request == null ? null : request.createdTo();
        if (from == null || to == null) {
            throw new BusinessException("INVALID_EXPORT_RANGE", HttpStatus.BAD_REQUEST,
                    "导出日期范围必填");
        }
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new BusinessException("INVALID_EXPORT_RANGE", HttpStatus.BAD_REQUEST,
                    "导出日期范围无效：起点不得晚于终点，且跨度不超过 31 天");
        }
        if (to.isAfter(today)) {
            throw new BusinessException("INVALID_EXPORT_RANGE", HttpStatus.BAD_REQUEST,
                    "导出日期范围无效：结束日期不得晚于上海当日");
        }
        return new LocalDate[] { from, to };
    }

    private static String validateStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        if (!EXPORTABLE_STATUSES.contains(status)) {
            throw new BusinessException("INVALID_STATUS", HttpStatus.BAD_REQUEST, "任务状态无效");
        }
        return status;
    }

    private static Integer validateStage(Integer stage) {
        if (stage == null) {
            return null;
        }
        if (!EXPORTABLE_STAGES.contains(stage)) {
            throw new BusinessException("INVALID_STAGE", HttpStatus.BAD_REQUEST, "催缴阶段无效");
        }
        return stage;
    }

    private static void requireFinancialRole() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> roles = authentication == null ? Set.of() : authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        if (!roles.contains("ROLE-003")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅 ROLE-003 可导出催缴数据");
        }
    }

    private static OperationsEvent createAuditEvent(TenantContext context,
                                                    CollectionTaskExportRequest request,
                                                    Instant asOf,
                                                    UUID requestId,
                                                    String result,
                                                    Integer rowCount) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> summary = new LinkedHashMap<>();
        // 日期必须是 String：AuditEventCanonicalizer 不接受 LocalDate 等非白名单类型
        summary.put("createdFrom", request == null || request.createdFrom() == null
                ? null : request.createdFrom().toString());
        summary.put("createdTo", request == null || request.createdTo() == null
                ? null : request.createdTo().toString());
        summary.put("filterFields", filterFields(request));
        summary.put("result", result);
        summary.put("rowCount", rowCount);
        return new OperationsEvent(eventId, context.tenantId(), context.communityId(), asOf,
                AuditEvent.DOMAIN_COLLECTION, AuditEvent.ACTOR_STAFF, context.operatorId(), null,
                null, "COLLECTION_TASKS_EXPORTED", null, "collection_task_export", eventId,
                null, null, result, null, requestId.toString(), summary);
    }

    private static List<String> filterFields(CollectionTaskExportRequest request) {
        if (request == null) return List.of();
        List<String> fields = new ArrayList<>();
        if (request.status() != null && !request.status().isBlank()) fields.add("status");
        if (request.stage() != null) fields.add("stage");
        return List.copyOf(fields);
    }
}
