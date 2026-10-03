package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.NotificationRateLimitException;
import com.propertyagent.server.operations.application.OwnerNotificationApplicationService;
import com.propertyagent.server.operations.dto.OwnerNotificationDtos;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

/** C09 管理端公告批次与业主本人收件箱。 */
@RestController
public class OwnerNotificationController {
    private final OwnerNotificationApplicationService service;
    public OwnerNotificationController(OwnerNotificationApplicationService service) { this.service = service; }

    @PostMapping("/api/v1/owner-notification-batches/preview")
    public OwnerNotificationDtos.Preview preview(@Valid @RequestBody OwnerNotificationDtos.Draft request) {
        return service.preview(request);
    }

    @PostMapping("/api/v1/owner-notification-batches")
    public ResponseEntity<OwnerNotificationDtos.Batch> submit(
            @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody OwnerNotificationDtos.Submit request) {
        var result = service.submit(request, key);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .header("Idempotency-Replayed", Boolean.toString(result.replayed()))
                .body(result.batch());
    }

    @GetMapping("/api/v1/owner-notification-batches/{batchId}")
    public OwnerNotificationDtos.Batch get(@PathVariable UUID batchId) { return service.get(batchId); }

    @GetMapping("/api/v1/owner/notices")
    public OwnerNotificationDtos.NoticePage notices(
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.notices(offset, limit);
    }

    @ExceptionHandler(NotificationRateLimitException.class)
    public ProblemDetail rateLimit(NotificationRateLimitException exception, HttpServletResponse response) {
        response.setHeader("Retry-After", Long.toString(exception.retryAfter()));
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
        problem.setType(URI.create("urn:problem:notification_rate_limited"));
        problem.setTitle(exception.getCode());
        problem.setProperty("code", exception.getCode());
        return problem;
    }
}
