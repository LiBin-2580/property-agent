package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.AuditExceptionCaseService;
import com.propertyagent.server.operations.dto.AuditExceptionCasePage;
import com.propertyagent.server.operations.dto.AuditExceptionCaseResponse;
import com.propertyagent.server.shared.BusinessException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 审计异常 Case 端点（P016-B02-C05 / PAGE-AUDIT-002）。
 *
 * <p>角色门禁在 SecurityConfig 放行 ROLE-001～004 到应用层，由服务层再限制 ROLE-001，
 * 以便按 BR-033 记录已认证内部角色的写拒绝审计。</p>
 */
@RestController
@RequestMapping("/api/v1")
public class AuditExceptionCaseController {

    private final AuditExceptionCaseService service;

    public AuditExceptionCaseController(AuditExceptionCaseService service) {
        this.service = service;
    }

    @PostMapping("/audit-events/{eventId}/exception-case")
    public ResponseEntity<AuditExceptionCaseResponse> createAuditExceptionCase(@PathVariable UUID eventId) {
        AuditExceptionCaseService.CreateResult result = service.createFromEvent(eventId);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.body());
    }

    @GetMapping("/audit-exception-cases")
    public AuditExceptionCasePage listAuditExceptionCases(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID assigneeActorId,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.list(status, assigneeActorId, unassigned, offset, limit);
    }

    @GetMapping("/audit-exception-cases/{caseId}")
    public AuditExceptionCaseResponse getAuditExceptionCase(@PathVariable UUID caseId) {
        return service.get(caseId);
    }

    @PostMapping("/audit-exception-cases/{caseId}/claim")
    public AuditExceptionCaseResponse claimAuditExceptionCase(
            @PathVariable UUID caseId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        return service.claim(caseId, parseIfMatch(ifMatch));
    }

    @PostMapping("/audit-exception-cases/{caseId}/reassign")
    public AuditExceptionCaseResponse reassignAuditExceptionCase(
            @PathVariable UUID caseId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody(required = false) ReassignRequest request) {
        return service.reassign(caseId, parseIfMatch(ifMatch),
                request == null ? null : request.assigneeActorId());
    }

    @PostMapping("/audit-exception-cases/{caseId}/close")
    public AuditExceptionCaseResponse closeAuditExceptionCase(
            @PathVariable UUID caseId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody(required = false) CloseRequest request) {
        return service.close(caseId, parseIfMatch(ifMatch),
                request == null ? null : request.resolution(),
                request == null ? null : request.reason());
    }

    @PostMapping("/audit-exception-cases/{caseId}/reopen")
    public AuditExceptionCaseResponse reopenAuditExceptionCase(
            @PathVariable UUID caseId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody(required = false) ReopenRequest request) {
        return service.reopen(caseId, parseIfMatch(ifMatch), request == null ? null : request.reason());
    }

    /** 必需 If-Match 十进制版本；缺失/非法为 400 VALIDATION_FAILED。 */
    private static long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "缺少 If-Match 版本头");
        }
        long version;
        try {
            version = Long.parseLong(ifMatch.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 格式错误");
        }
        if (version < 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 不能为负数");
        }
        return version;
    }

    public record ReassignRequest(UUID assigneeActorId) {}

    public record CloseRequest(String resolution, String reason) {}

    public record ReopenRequest(String reason) {}
}
