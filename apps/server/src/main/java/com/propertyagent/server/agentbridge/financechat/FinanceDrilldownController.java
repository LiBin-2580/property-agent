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
@RequestMapping("/api/v1/staff-assistant/finance-chat/turns/{turnId}")
public class FinanceDrilldownController {
    private final FinanceDrilldownService drilldown;

    public FinanceDrilldownController(FinanceDrilldownService drilldown) {
        this.drilldown = drilldown;
    }

    @PostMapping(path = "/payers", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FinanceDrilldownService.Page<FinanceDrilldownService.Payer>> payers(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(RequestScopeGuard.OVERVIEW_HEADER) String expected,
            @RequestBody String raw) {
        var scope = scope(request, turnId, session, expected);
        var page = FinanceDrilldownRequest.page(raw);
        return noStore(drilldown.payers(scope, page));
    }

    @PostMapping(path = "/payer-bills", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FinanceDrilldownService.Page<FinanceDrilldownService.Bill>> bills(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(RequestScopeGuard.OVERVIEW_HEADER) String expected,
            @RequestBody String raw) {
        var scope = scope(request, turnId, session, expected);
        var selection = FinanceDrilldownRequest.payer(raw);
        return noStore(drilldown.bills(scope, selection));
    }

    @PostMapping(path = "/bill-selection", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FinanceDrilldownService.Locator> resolve(
            HttpServletRequest request,
            @PathVariable UUID turnId,
            @RequestHeader("X-Expected-Staff-Session") String session,
            @RequestHeader(RequestScopeGuard.OVERVIEW_HEADER) String expected,
            @RequestBody String raw) {
        var scope = scope(request, turnId, session, expected);
        return noStore(drilldown.resolve(scope, FinanceDrilldownRequest.choice(raw)));
    }

    private static FinanceDrilldownRefs.Scope scope(
            HttpServletRequest request, UUID turnId, String session, String expected) {
        RequestScopeGuard.requireMatch(expected, "ASSISTANT_SESSION_CHANGED", "当前会话与页面不符");
        var staff = StaffAssistantSession.scope();
        StaffAssistantSession.matchSession(request, staff, session);
        return new FinanceDrilldownRefs.Scope(staff, turnId, session);
    }

    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
