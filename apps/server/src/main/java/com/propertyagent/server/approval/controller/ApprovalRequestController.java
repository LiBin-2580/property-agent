package com.propertyagent.server.approval.controller;
import com.propertyagent.server.approval.application.ApprovalRequestApplicationService;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.shared.RequestScopeGuard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.time.LocalDate;
import java.util.UUID;
@RestController @RequestMapping("/api/v1/approval-requests")
public class ApprovalRequestController {
 private final ApprovalRequestApplicationService service; public ApprovalRequestController(ApprovalRequestApplicationService service){this.service=service;}
 @GetMapping
 public ApprovalDtos.ApprovalRequestPage list(
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope,
         @RequestParam(required=false) String status,
         @RequestParam(required=false) String scope,
         @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate createdFrom,
         @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate createdTo,
         @RequestParam(required=false) String riskLevel,
         @RequestParam(defaultValue="0") @Min(0) long offset,
         @RequestParam(defaultValue="20") @Min(1) @Max(100) int limit) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.list(status, scope, createdFrom, createdTo, riskLevel, offset, limit);
 }

 @GetMapping("/{requestId}")
 public ApprovalDtos.ApprovalRequestResponse get(
         @PathVariable UUID requestId,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.get(requestId);
 }

 @GetMapping("/{requestId}/activity")
 public ApprovalDtos.ApprovalActivityResponse activity(
         @PathVariable UUID requestId,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.activity(requestId);
 }
 @PostMapping("/{requestId}/approve")
 public ResponseEntity<ApprovalDtos.ApprovalRequestResponse> approve(
         @PathVariable UUID requestId,
         @RequestHeader("If-Match") String version,
         @RequestHeader("Idempotency-Key") String key,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope,
         @Valid @RequestBody ApprovalDtos.ApprovalDecisionRequest decision) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     var result = service.approve(requestId, version, key, decision);
     var response = ResponseEntity.ok();
     if (result.replayed()) response.header("Idempotency-Replayed", "true");
     return response.body(result.payload());
 }

 @PostMapping("/{requestId}/reject")
 public ApprovalDtos.ApprovalRequestResponse reject(
         @PathVariable UUID requestId,
         @RequestHeader("If-Match") String version,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope,
         @Valid @RequestBody ApprovalDtos.ApprovalDecisionRequest decision) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.reject(requestId, version, decision);
 }

 @PostMapping("/{requestId}/return")
 public ApprovalDtos.ApprovalRequestResponse returnRequest(
         @PathVariable UUID requestId,
         @RequestHeader("If-Match") String version,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope,
         @Valid @RequestBody ApprovalDtos.ApprovalDecisionRequest decision) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.returnRequest(requestId, version, decision);
 }

 @PostMapping("/{requestId}/withdraw")
 public ApprovalDtos.ApprovalRequestResponse withdraw(
         @PathVariable UUID requestId,
         @RequestHeader("If-Match") String version,
         @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope) {
     RequestScopeGuard.requireApprovalMatch(expectedScope);
     return service.withdraw(requestId, version);
 }
}
