package com.propertyagent.server.customerservice.controller;

import com.propertyagent.server.customerservice.application.MessageSendService;
import com.propertyagent.server.customerservice.application.OwnerConversationApplicationService;
import com.propertyagent.server.customerservice.dto.ConversationResponseAssembler;
import com.propertyagent.server.customerservice.dto.OwnerConversationCreateRequest;
import com.propertyagent.server.customerservice.dto.OwnerConversationPage;
import com.propertyagent.server.customerservice.dto.OwnerConversationResponse;
import com.propertyagent.server.customerservice.dto.OwnerMessageCreateRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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

import java.util.UUID;

/**
 * 业主对话端点（契约 tag：owner-conversations，ROLE-005）。
 *
 * <p>只做协议适配（编码约定 §2.3）；路由角色门禁见 SecurityConfig
 * （/api/v1/owner/conversations** → ROLE-005）。</p>
 */
@RestController
@RequestMapping("/api/v1/owner/conversations")
@Validated
public class OwnerConversationController {

    private final OwnerConversationApplicationService applicationService;

    public OwnerConversationController(OwnerConversationApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping
    public ResponseEntity<OwnerConversationResponse> createOwnerConversation(
            @Valid @RequestBody OwnerConversationCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(applicationService.createOwnerConversation(request));
    }

    @GetMapping
    public OwnerConversationPage listOwnerConversations(
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listOwnerConversations(offset, limit);
    }

    @GetMapping("/{conversationId}")
    public OwnerConversationResponse getOwnerConversation(@PathVariable UUID conversationId) {
        return applicationService.getOwnerConversation(conversationId);
    }

    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<com.propertyagent.server.customerservice.dto.MessageResponse>
    createOwnerMessage(@PathVariable UUID conversationId,
                       @Valid @RequestBody OwnerMessageCreateRequest request,
                       @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey) {
        MessageSendService.SendResult result =
                applicationService.createOwnerMessage(conversationId, request, idempotencyKey);
        // 业主端响应一律经 owner 投影裁剪内部 versionId/sectionId（P018 §5.2）。
        com.propertyagent.server.customerservice.dto.MessageResponse response =
                ConversationResponseAssembler.ownerMessage(result.response());
        if (result.replayed()) {
            return ResponseEntity.ok()
                    .header("Idempotency-Replayed", "true")
                    .body(response);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}