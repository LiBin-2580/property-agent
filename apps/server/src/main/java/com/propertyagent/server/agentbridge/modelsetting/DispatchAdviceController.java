package com.propertyagent.server.agentbridge.modelsetting;

import static com.propertyagent.server.agentbridge.modelsetting.AssistantModelController.*;

import com.propertyagent.server.shared.RequestScopeGuard;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff-assistant/dispatch-advice")
public class DispatchAdviceController {
    private final DispatchAdviceService advice;

    public DispatchAdviceController(DispatchAdviceService advice) {
        this.advice = advice;
    }

    @GetMapping("/context")
    public ResponseEntity<DispatchAdviceService.Context> context(
            HttpServletRequest request,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        checkScope(expected);
        var scope = scope();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(advice.context(scope, sessionContext(request, scope)));
    }

    @GetMapping("/current")
    public ResponseEntity<DispatchAdviceService.Current> current(
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        checkScope(expected);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(advice.current(scope()));
    }

    @PostMapping("/turns")
    public ResponseEntity<DispatchAdviceService.View> accept(
            HttpServletRequest request,
            @RequestHeader("X-Expected-Staff-Session") String expected,
            @RequestHeader("Idempotency-Key") String key)
            throws IOException {
        var scope = scope();
        matchSession(request, scope, expected);
        if (request.getInputStream().read() != -1) {
            throw new com.propertyagent.server.shared.BusinessException(
                    "VALIDATION_FAILED",
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "固定任务不接受自定义参数");
        }
        return ResponseEntity.accepted()
                .cacheControl(CacheControl.noStore())
                .body(advice.accept(scope, uuid(key)));
    }

    @GetMapping("/turns/{turnId}")
    public ResponseEntity<DispatchAdviceService.View> read(
            @PathVariable UUID turnId,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        checkScope(expected);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(advice.get(scope(), turnId));
    }

    @GetMapping("/turn-receipts/{requestKey}")
    public ResponseEntity<AssistantModelService.Receipt> findDispatchAdviceReceipt(
            @PathVariable UUID requestKey,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expected) {
        checkScope(expected);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(advice.receipt(scope(), requestKey));
    }
}
