package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.AuditEventQueryService;
import com.propertyagent.server.operations.application.AuditEventExportService;
import com.propertyagent.server.operations.dto.AuditEventExportRequest;
import com.propertyagent.server.operations.dto.AuditEventPage;
import com.propertyagent.server.operations.dto.AuditEventResponse;
import com.propertyagent.server.operations.dto.AuditEventStatisticsResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * 审计查询端点（M8-5a，GET /audit-events）。
 *
 * <p>角色门禁见 SecurityConfig（ROLE-001/002/003/004）。
 * 只读，不提供 UPDATE/DELETE 端点。</p>
 */
@RestController
@RequestMapping("/api/v1/audit-events")
public class AuditEventController {

    private final AuditEventQueryService queryService;
    private final AuditEventExportService exportService;

    public AuditEventController(AuditEventQueryService queryService, AuditEventExportService exportService) {
        this.queryService = queryService;
        this.exportService = exportService;
    }

    @PostMapping(value = "/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> exportAuditEvents(@RequestBody AuditEventExportRequest request) {
        byte[] csv = exportService.export(request);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("audit-events.csv", StandardCharsets.UTF_8).build().toString())
                .body(csv);
    }

    @GetMapping
    public AuditEventPage listAuditEvents(
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String businessDomain,
            @RequestParam(required = false) String actorType,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) UUID objectId,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return queryService.list(businessDomain, actorType,
                actorId != null ? actorId.toString() : null, action,
                objectType, objectId, result, riskLevel, correlationId,
                from, to, offset, limit);
    }

    @GetMapping("/{eventId}")
    public AuditEventResponse getAuditEvent(@PathVariable UUID eventId) {
        return queryService.getEvent(eventId);
    }

    @GetMapping("/statistics")
    public AuditEventStatisticsResponse getAuditEventStatistics() {
        return queryService.getStatistics();
    }
}
