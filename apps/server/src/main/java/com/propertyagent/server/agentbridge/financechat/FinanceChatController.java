package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.agentbridge.StaffAssistantSession;
import com.propertyagent.server.shared.RequestScopeGuard;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff-assistant/finance-chat")
public class FinanceChatController {
    private final FinanceChatService chat;

    public FinanceChatController(FinanceChatService chat) {
        this.chat = chat;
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

    private static void check(String expected) {
        RequestScopeGuard.requireMatch(expected, "ASSISTANT_SESSION_CHANGED", "当前会话与页面不符");
    }

    private static <T> ResponseEntity<T> view(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }
}
