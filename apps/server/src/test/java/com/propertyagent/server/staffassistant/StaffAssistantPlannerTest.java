package com.propertyagent.server.staffassistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.StaffReadToolSource.Tool;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StaffAssistantPlannerTest {
    private static final String PATH = "/internal/runtime/staff-assistant/plan";
    private static final String TRACE = "fixture-staff-trace";
    private static final LocalDate SHANGHAI_TODAY = LocalDate.of(2026, 11, 16);
    private static final List<Tool> TOOLS = List.of(new Tool("billing_unpaid_people", "统计未缴人数",
            List.of("ROLE-003"), Map.of("periodStart", "账期开始，YYYY-MM-DD", "minArrearsDays", "整数")));

    private final ServiceAuthSigner signer = new ServiceAuthSigner("staff-planner-test-secret");
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
    private HttpServer server;
    private StaffAssistantPlanner planner;
    private volatile Reply reply;

    @BeforeEach
    void startLoopbackServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::recordAndReply);
        server.start();
        planner = new StaffAssistantPlanner("http://127.0.0.1:" + server.getAddress().getPort(), signer);
    }

    @AfterEach
    void stopLoopbackServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsOnlyPlannerInputsAndSignsTheActualHttpBody() throws IOException {
        reply = new Reply(200, """
                {"status":"QUERY","calls":[{"tool":"billing_unpaid_people",
                  "filters":{"periodStart":"2026-11-01","minArrearsDays":15}}]}
                """);
        var previous = new StaffAssistantController.Anchor("billing_unpaid_people", Map.of("periodStart", "2026-11-01"));

        var plan = planner.plan(TRACE, "只看逾期15天以上", TOOLS, previous, SHANGHAI_TODAY);

        assertThat(plan.status()).isEqualTo("QUERY");
        assertThat(plan.message()).isNull();
        assertThat(plan.calls()).containsExactly(new StaffAssistantPlanner.Invocation("billing_unpaid_people",
                Map.of("periodStart", "2026-11-01", "minArrearsDays", 15)));

        RecordedRequest request = recorded.get();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(PATH);
        assertThat(request.headers().getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(mapper.readTree(request.body())).isEqualTo(mapper.readTree("""
                {
                  "traceId": "fixture-staff-trace",
                  "message": "只看逾期15天以上",
                  "tools": [{
                    "name": "billing_unpaid_people",
                    "description": "统计未缴人数",
                    "filters": {"periodStart": "账期开始，YYYY-MM-DD", "minArrearsDays": "整数"}
                  }],
                  "previous": {"tool": "billing_unpaid_people", "filters": {"periodStart": "2026-11-01"}},
                  "today": "2026-11-16"
                }
                """));

        // Recompute from the received method, target and raw bytes using the supplied nonce and time.
        long timestamp = Long.parseLong(request.headers().getFirst("X-Timestamp"));
        String nonce = request.headers().getFirst("X-Nonce");
        assertThat(UUID.fromString(nonce).toString()).isEqualTo(nonce);
        signer.signWithFixedParams("POST", PATH, request.body(), timestamp, nonce).forEach(
                (name, expected) -> assertThat(request.headers().get(name)).as(name).containsExactly(expected));
    }

    @Test
    void deserializesClarificationWithoutToolCalls() {
        reply = new Reply(200, "{\"status\":\"CLARIFY\",\"message\":\"请补充要查询的月份或日期范围。\"}");

        var plan = planner.plan(TRACE, "查欠费", TOOLS, null, SHANGHAI_TODAY);

        assertThat(plan.status()).isEqualTo("CLARIFY");
        assertThat(plan.message()).isEqualTo("请补充要查询的月份或日期范围。");
        assertThat(plan.calls()).isNull();
    }

    @Test
    void treatsRuntimeUnavailableAsAnHttpFailure() {
        reply = new Reply(503, "{\"detail\":{\"code\":\"STAFF_ASSISTANT_PLANNER_UNAVAILABLE\"}}");

        var failure = assertThrows(RestClientResponseException.class,
                () -> planner.plan(TRACE, "查欠费", TOOLS, null, SHANGHAI_TODAY));

        assertThat(failure.getStatusCode().value()).isEqualTo(503);
        assertThat(failure.getResponseBodyAsString()).contains("STAFF_ASSISTANT_PLANNER_UNAVAILABLE");
    }

    private void recordAndReply(HttpExchange exchange) throws IOException {
        try (exchange) {
            recorded.set(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes()));
            Reply current = reply;
            byte[] response = current.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(current.status(), response.length);
            exchange.getResponseBody().write(response);
        }
    }

    private record RecordedRequest(String method, String path, Headers headers, byte[] body) {}
    private record Reply(int status, String body) {}
}
