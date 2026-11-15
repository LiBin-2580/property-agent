package com.propertyagent.server.staffassistant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.shared.StaffReadToolSource.Section;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record StaffAssistantResult(
        String status, String message, String tool, Map<String, Object> filters,
        Map<String, Object> conditions, Instant calledAt, String traceId,
        List<Section> sections, List<Call> calls) {

    public record Call(String tool, String status, Instant calledAt) {}
}
