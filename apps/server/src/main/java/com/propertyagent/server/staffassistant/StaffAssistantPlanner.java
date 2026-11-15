package com.propertyagent.server.staffassistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.StaffReadToolSource.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Component
class StaffAssistantPlanner {
    private static final String PATH = "/internal/runtime/staff-assistant/plan";
    private final RestClient runtime;
    private final ServiceAuthSigner signer;
    private final ObjectMapper mapper = new ObjectMapper();

    StaffAssistantPlanner(@Value("${agent-runtime.url:http://127.0.0.1:8081}") String runtimeUrl,
                          ServiceAuthSigner signer) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(2_000);
        requestFactory.setReadTimeout(24_000);
        this.runtime = RestClient.builder().baseUrl(runtimeUrl).requestFactory(requestFactory).build();
        this.signer = signer;
    }

    Plan plan(String traceId, String message, List<Tool> tools,
              StaffAssistantController.Anchor previous, LocalDate today) {
        List<ToolSchema> schemas = tools.stream()
                .map(tool -> new ToolSchema(tool.name(), tool.description(), tool.filters())).toList();
        try {
            byte[] bytes = mapper.writeValueAsBytes(new PlanningRequest(traceId, message, schemas, previous, today.toString()));
            return runtime.post().uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setAll(signer.sign("POST", PATH, bytes)))
                    .body(bytes)
                    .retrieve().body(Plan.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize staff assistant planning request", ex);
        }
    }

    private record PlanningRequest(String traceId, String message, List<ToolSchema> tools,
                                   StaffAssistantController.Anchor previous, String today) {}
    private record ToolSchema(String name, String description, Map<String, String> filters) {}
    record Invocation(String tool, Map<String, Object> filters) {}
    record Plan(String status, String message, List<Invocation> calls) {}
}
