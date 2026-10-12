package com.propertyagent.server.customerservice.controller;

import com.propertyagent.server.customerservice.application.ConversationApplicationService;
import com.propertyagent.server.customerservice.application.ConversationWorkOrderApplicationService;
import com.propertyagent.server.customerservice.application.MessageSendService;
import com.propertyagent.server.customerservice.application.StaffConversationCreateApplicationService;
import com.propertyagent.server.customerservice.dto.ConversationControlStateResponse;
import com.propertyagent.server.customerservice.dto.ConversationDetailResponse;
import com.propertyagent.server.customerservice.dto.ConversationPage;
import com.propertyagent.server.customerservice.dto.ConversationStatisticsResponse;
import com.propertyagent.server.customerservice.dto.MessageResponse;
import com.propertyagent.server.customerservice.dto.StaffMessageCreateRequest;
import com.propertyagent.server.customerservice.dto.StaffConversationCreateRequest;
import com.propertyagent.server.customerservice.dto.TakeoverRequest;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.UUID;

/**
 * 客服对话端点（契约 tag：conversations，ROLE-001/002）。
 *
 * <p>只做协议适配（编码约定 §2.3）；路由角色门禁见 SecurityConfig
 * （/api/v1/conversations** → ROLE-001/002）；接管/归还属 P004-M3-3。</p>
 */
@RestController
@RequestMapping("/api/v1/conversations")
@Validated
public class ConversationController {

    private final ConversationApplicationService applicationService;
    private final StaffConversationCreateApplicationService staffConversationCreateApplicationService;
    private final ConversationWorkOrderApplicationService conversationWorkOrderApplicationService;

    public ConversationController(ConversationApplicationService applicationService,
                                  StaffConversationCreateApplicationService staffConversationCreateApplicationService,
                                  ConversationWorkOrderApplicationService conversationWorkOrderApplicationService) {
        this.applicationService = applicationService;
        this.staffConversationCreateApplicationService = staffConversationCreateApplicationService;
        this.conversationWorkOrderApplicationService = conversationWorkOrderApplicationService;
    }

    @GetMapping
    public ConversationPage listConversations(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String controlState,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listConversations(status, controlState, keyword, offset, limit);
    }

    /**
     * GET /conversations/statistics：全量授权结果集统计（FR-CS-011、AC-047）。
     * 与列表共享 status/controlState/keyword 筛选语义，不接收分页参数。
     */
    @GetMapping("/statistics")
    public ConversationStatisticsResponse getConversationStatistics(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate statDate,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String controlState,
            @RequestParam(required = false) String keyword) {
        return applicationService.getConversationStatistics(statDate, status, controlState, keyword);
    }

    @PostMapping
    public ResponseEntity<ConversationDetailResponse> createStaffConversation(
            @RequestBody JsonNode body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey) {
        StaffConversationCreateApplicationService.CreateResult result =
                staffConversationCreateApplicationService.create(
                        StaffConversationCreateRequest.parse(body), idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) {
            response.header("Idempotency-Replayed", "true");
        }
        return response.body(result.response());
    }

    /** POST /conversations/{id}/work-orders：按23.c来源/幂等规则人工转单。 */
    @PostMapping("/{conversationId}/work-orders")
    public ResponseEntity<ManualWorkOrderCommands.CreatedWorkOrder> createWorkOrderFromConversation(
            @PathVariable UUID conversationId,
            @RequestBody JsonNode body,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        ConversationWorkOrderApplicationService.CreateResult result =
                conversationWorkOrderApplicationService.create(conversationId, body, idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) response.header("Idempotency-Replayed", "true");
        return response.body(result.response());
    }

    @GetMapping("/{conversationId}")
    public ConversationDetailResponse getConversation(@PathVariable UUID conversationId) {
        return applicationService.getConversation(conversationId);
    }

    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<MessageResponse> createStaffMessage(
            @PathVariable UUID conversationId,
            @Valid @RequestBody StaffMessageCreateRequest request,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey) {
        MessageSendService.SendResult result =
                applicationService.createStaffMessage(conversationId, request, idempotencyKey);
        if (result.replayed()) {
            return ResponseEntity.ok()
                    .header("Idempotency-Replayed", "true")
                    .body(result.response());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.response());
    }

    @PostMapping("/{conversationId}/takeover")
    public ConversationControlStateResponse takeoverConversation(
            @PathVariable UUID conversationId,
            @Valid @RequestBody TakeoverRequest request) {
        return applicationService.takeoverConversation(conversationId, request);
    }

    @PostMapping("/{conversationId}/release")
    public ConversationControlStateResponse releaseConversation(@PathVariable UUID conversationId) {
        return applicationService.releaseConversation(conversationId);
    }
}
