package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.agentbridge.StaffAssistantSession;
import com.propertyagent.server.agentbridge.queryloop.AssistantChatQuota;
import com.propertyagent.server.shared.RequestScopeGuard;
import com.propertyagent.server.shared.TenantContext;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff-assistant/finance-chat")
public class FinanceChatController {
    private final FinanceChatService chat;
    private final FinanceChatStreams streams;

    public FinanceChatController(FinanceChatService chat, FinanceChatStreams streams) {
        this.chat = chat;
        this.streams = streams;
    }

    @GetMapping("/context")
    public ResponseEntity<FinanceChatService.Context> context(
            HttpServletRequest request,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        check(expected);
        var scope = StaffAssistantSession.scope();
        return view(chat.context(scope, StaffAssistantSession.sessionContext(request, scope)));
    }

    @PostMapping(path = "/turns", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FinanceChatService.View> submit(
            HttpServletRequest request,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody String json) {
        check(expected);
        var scope = StaffAssistantSession.scope();
        StaffAssistantSession.matchSession(request, scope, session);
        var turn = chat.submit(scope, FinanceChatCommand.uuid(key), FinanceChatCommand.parse(json));
        int http = "SUBMITTED".equals(turn.status()) || "RUNNING".equals(turn.status()) ? 202 : 200;
        return ResponseEntity.status(http).cacheControl(CacheControl.noStore()).body(turn);
    }

    @GetMapping("/turns/{turnId}")
    public ResponseEntity<FinanceChatService.View> read(
            @PathVariable UUID turnId,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        check(expected);
        return view(chat.read(StaffAssistantSession.scope(), turnId));
    }

    @GetMapping("/turn-receipts/{requestKey}")
    public ResponseEntity<FinanceChatService.Receipt> receipt(
            @PathVariable UUID requestKey,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        check(expected);
        return view(chat.receipt(StaffAssistantSession.scope(), requestKey));
    }

    @GetMapping("/conversations")
    public ResponseEntity<FinanceChatService.HistoryItems<FinanceChatService.RecentConversation>>
            conversations(
                    HttpServletRequest request,
                    @RequestHeader("X-Expected-Staff-Session") String session,
                    @RequestParam(required = false) Integer limit,
                    @RequestParam(required = false) String cursor,
                    @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                            String expected) {
        check(expected);
        var scope = StaffAssistantSession.scope();
        StaffAssistantSession.matchSession(request, scope, session);
        return view(chat.recentConversations(scope, limit, cursor));
    }

    @GetMapping("/conversations/{conversationId}/turns")
    public ResponseEntity<FinanceChatService.HistoryItems<FinanceChatService.SavedTurn>>
            conversationTurns(
                    HttpServletRequest request,
                    @PathVariable UUID conversationId,
                    @RequestHeader("X-Expected-Staff-Session") String session,
                    @RequestParam(required = false) Integer limit,
                    @RequestParam(required = false) String cursor,
                    @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                            String expected) {
        check(expected);
        var scope = StaffAssistantSession.scope();
        StaffAssistantSession.matchSession(request, scope, session);
        return view(chat.recentTurns(scope, conversationId, limit, cursor));
    }

    @PatchMapping(path = "/conversations/{conversationId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> rename(
            HttpServletRequest request,
            @PathVariable UUID conversationId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected,
            @RequestBody String json) {
        var scope = checkedScope(request, session, expected);
        var body = FinanceChatCommand.object(json);
        if (body.size() != 1) throw FinanceChatCommand.invalid();
        String title = FinanceChatCommand.text(body, "title").strip();
        if (title.isBlank() || title.codePointCount(0, title.length()) > 80
                || title.codePoints().anyMatch(Character::isISOControl)) throw FinanceChatCommand.invalid();
        chat.renameConversation(scope, conversationId, title);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/conversations/{conversationId}")
    public ResponseEntity<Void> delete(
            HttpServletRequest request,
            @PathVariable UUID conversationId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected) {
        chat.deleteConversation(checkedScope(request, session, expected), conversationId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping(path = "/turns/{turnId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEvent,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected) {
        var scope = checkedScope(request, session, expected);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .body(streams.attach(scope, turnId, request.getSession(false).getId(), lastEvent));
    }

    @PostMapping("/turns/{turnId}/stop")
    public ResponseEntity<FinanceChatService.View> stop(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected) {
        return view(chat.stop(checkedScope(request, session, expected), turnId));
    }

    @GetMapping("/turns/{turnId}/trace")
    public ResponseEntity<FinanceChatService.Trace> trace(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected) {
        return view(chat.trace(checkedScope(request, session, expected), turnId));
    }

    @PostMapping(path = "/turns/{turnId}/feedback", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> feedback(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expected,
            @RequestBody String json) {
        var scope = checkedScope(request, session, expected);
        var input = FinanceChatCommand.object(json);
        if (!input.path("helpful").isBoolean() || input.size() != (input.has("reason") ? 2 : 1))
            throw FinanceChatCommand.invalid();
        String reason = input.has("reason") ? FinanceChatCommand.text(input, "reason").strip() : null;
        if (reason != null && (reason.codePointCount(0, reason.length()) > 300
                || reason.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')))
            throw FinanceChatCommand.invalid();
        chat.feedback(scope, turnId, new FinanceChatService.Feedback(
                input.get("helpful").asBoolean(), reason == null || reason.isBlank() ? null : reason));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(FinanceChatService.ConversationBusy.class)
    public org.springframework.http.ProblemDetail busy(FinanceChatService.ConversationBusy error) {
        var detail =
                org.springframework.http.ProblemDetail.forStatusAndDetail(
                        error.getStatus(), error.getMessage());
        detail.setTitle(error.getCode());
        detail.setType(java.net.URI.create("urn:problem:conversation_busy"));
        detail.setProperty("code", error.getCode());
        detail.setProperty("turnId", error.turnId);
        return detail;
    }

    @ExceptionHandler(AssistantChatQuota.LimitExceeded.class)
    public ResponseEntity<org.springframework.http.ProblemDetail> limited(
            AssistantChatQuota.LimitExceeded error) {
        var detail = org.springframework.http.ProblemDetail.forStatusAndDetail(
                error.getStatus(), error.getMessage());
        detail.setTitle(error.getCode());
        detail.setType(java.net.URI.create("urn:problem:rate_limited"));
        detail.setProperty("code", error.getCode());
        return ResponseEntity.status(error.getStatus())
                .header("Retry-After", Long.toString(error.retryAfter()))
                .cacheControl(CacheControl.noStore())
                .body(detail);
    }

    private static void check(String expected) {
        RequestScopeGuard.requireMatch(expected, "ASSISTANT_SESSION_CHANGED", "当前会话与页面不符");
    }

    private static TenantContext checkedScope(
            HttpServletRequest request, String session, String expected) {
        check(expected);
        var scope = StaffAssistantSession.scope();
        StaffAssistantSession.matchSession(request, scope, session);
        return scope;
    }

    private static <T> ResponseEntity<T> view(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }
}
