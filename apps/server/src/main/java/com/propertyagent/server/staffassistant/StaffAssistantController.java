package com.propertyagent.server.staffassistant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff-assistant")
class StaffAssistantController {
    private final StaffAssistantService service;

    StaffAssistantController(StaffAssistantService service) {
        this.service = service;
    }

    @PostMapping("/query")
    ResponseEntity<StaffAssistantResult> query(@Valid @RequestBody Query request, Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.query(request, auth));
    }

    record Query(@NotBlank @Size(max = 800) String message, @Valid Anchor previous,
                 @Min(1) @Max(10000) Integer page, Boolean replay, UUID expectedActorId) {}
    record Anchor(@NotBlank @Size(max = 80) String tool, @Size(max = 16) Map<String, Object> filters) {}
}
