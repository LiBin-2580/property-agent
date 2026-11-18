package com.propertyagent.server.agentbridge.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType.COLLECTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuntimeClientTest {

    private static final String OPERATIONS_PATH = "/internal/runtime/ops/snapshot";
    private static final String RUN_STATUS_PATH = "/internal/runtime/ops/run-status";
    private static final ServiceAuthSigner SIGNER = new ServiceAuthSigner("test-signing-key");
    private static final RuntimeOperationsSnapshot.Request REQUEST = new RuntimeOperationsSnapshot.Request(
            UUID.randomUUID(), UUID.randomUUID(), List.of(COLLECTION), 15, 60);
    private static final TaskRuntimeStatusPort.ReadRequest RUN_REQUEST = new TaskRuntimeStatusPort.ReadRequest(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "ORCHESTRATOR");

    @Test
    void payloadObjectDecodesJsonObjectInsteadOfDoubleEncodingIt() {
        Object payload = RuntimeClient.payloadObject("{\"conversationId\":\"abc\",\"attempt\":1}");

        Map<?, ?> decoded = assertInstanceOf(Map.class, payload);
        assertEquals("abc", decoded.get("conversationId"));
        assertEquals(1, decoded.get("attempt"));
    }

    @Test
    void operationsSnapshotSignsExactPostBodyAndDecodesRuntimeDates() throws IOException {
        String response = """
                {
                  "observedAt":"2026-11-15T16:02:00Z",
                  "agentTypes":["COLLECTION"],
                  "activeRuns":{"queued":1,"running":2,"waitingApproval":0,"waitingHuman":0},
                  "dailyRuns":[{"date":"2026-11-16","count":3}],
                  "recentFailures":2,
                  "longRunning":1
                }
                """;
        var captured = new AtomicReference<CapturedRequest>();
        HttpServer server = serveJson(OPERATIONS_PATH, 200, response, captured);
        try {
            var snapshot = client(server).readRuntimeOperationsSnapshot(REQUEST);

            var received = captured.get();
            assertNotNull(received);
            assertEquals("POST", received.method());
            assertEquals(OPERATIONS_PATH, received.path());
            var body = new ObjectMapper().readTree(received.body());
            assertEquals(REQUEST.tenantId().toString(), body.get("tenantId").asText());
            assertEquals(REQUEST.communityId().toString(), body.get("communityId").asText());
            assertEquals("COLLECTION", body.get("agentTypes").get(0).asText());
            assertEquals(15, body.get("failureWindowMinutes").asInt());
            assertEquals(60, body.get("runningAgeSeconds").asInt());
            long timestamp = Long.parseLong(received.headers().getFirst("X-Timestamp"));
            var expected = SIGNER.signWithFixedParams(received.method(), received.path(), received.body(),
                    timestamp, received.headers().getFirst("X-Nonce"));
            expected.forEach((name, value) -> assertEquals(value, received.headers().getFirst(name)));

            assertEquals(Instant.parse("2026-11-15T16:02:00Z"), snapshot.observedAt());
            assertEquals(LocalDate.of(2026, 11, 16), snapshot.dailyRuns().get(0).date());
            assertEquals(2L, snapshot.activeRuns().running());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void operationsSnapshotNormalizesHttpErrorWithoutExposingRuntimeBody() throws IOException {
        assertSanitizedFailure(503, "{\"detail\":\"private Runtime error\"}");
    }

    @Test
    void operationsSnapshotNormalizesMalformedJson() throws IOException {
        assertSanitizedFailure(200, "invalid Runtime response");
    }

    @Test
    void runStatusSignsExactPostBodyAndDecodesStatusAndTimestamps() throws IOException {
        String response = """
                {
                  "status":"WAITING_APPROVAL",
                  "createdAt":"2026-11-15T16:00:00Z",
                  "updatedAt":"2026-11-15T16:01:00Z",
                  "observedAt":"2026-11-15T16:02:00Z"
                }
                """;
        var captured = new AtomicReference<CapturedRequest>();
        var server = serveJson(RUN_STATUS_PATH, 200, response, captured);
        try {
            var snapshot = client(server).readRuntimeRunStatus(RUN_REQUEST).orElseThrow();

            var received = captured.get();
            assertNotNull(received);
            assertEquals("POST", received.method());
            assertEquals(RUN_STATUS_PATH, received.path());
            var body = new ObjectMapper().readTree(received.body());
            assertEquals(4, body.size());
            assertEquals(RUN_REQUEST.runId().toString(), body.get("runId").asText());
            assertEquals(RUN_REQUEST.tenantId().toString(), body.get("tenantId").asText());
            assertEquals(RUN_REQUEST.communityId().toString(), body.get("communityId").asText());
            assertEquals("ORCHESTRATOR", body.get("agentType").asText());
            long timestamp = Long.parseLong(received.headers().getFirst("X-Timestamp"));
            var signature = SIGNER.signWithFixedParams("POST", RUN_STATUS_PATH, received.body(),
                    timestamp, received.headers().getFirst("X-Nonce"));
            signature.forEach((name, value) -> assertEquals(value, received.headers().getFirst(name)));
            assertEquals(TaskRuntimeStatusPort.RunStatus.WAITING_APPROVAL, snapshot.status());
            assertEquals(Instant.parse("2026-11-15T16:00:00Z"), snapshot.createdAt());
            assertEquals(Instant.parse("2026-11-15T16:01:00Z"), snapshot.updatedAt());
            assertEquals(Instant.parse("2026-11-15T16:02:00Z"), snapshot.observedAt());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void runStatusHandlesNotRecordedAndSanitizesUnreadableResponses() throws IOException {
        var server = serveJson(RUN_STATUS_PATH, 404, "{\"code\":\"RUNTIME_RUN_NOT_FOUND\"}", new AtomicReference<>());
        try {
            assertEquals(java.util.Optional.empty(), client(server).readRuntimeRunStatus(RUN_REQUEST));
        } finally {
            server.stop(0);
        }
        assertRunStatusUnavailable(503, "{\"detail\":\"private Runtime error\"}");
        assertRunStatusUnavailable(404, "{\"detail\":\"Not Found\"}");
        assertRunStatusUnavailable(404, "unparseable response");
        assertRunStatusUnavailable(404, "  ");
        assertRunStatusUnavailable(404, "{\"code\":\"RUNTIME_RUN_NOT_FOUND\"} false");
        assertRunStatusUnavailable(404, "{\"code\":\"RUNTIME_RUN_NOT_FOUND\",\"detail\":\"" + "x".repeat(4096) + "\"}");
        assertRunStatusUnavailable(200, "unparseable response");
        assertRunStatusUnavailable(200, "null");
    }

    private static void assertRunStatusUnavailable(int status, String response) throws IOException {
        var server = serveJson(RUN_STATUS_PATH, status, response, new AtomicReference<>());
        try {
            var error = assertThrows(RuntimeUnavailableException.class,
                    () -> client(server).readRuntimeRunStatus(RUN_REQUEST));
            assertEquals("Runtime 运行状态暂不可用", error.getMessage());
            assertNull(error.getCause());
        } finally {
            server.stop(0);
        }
    }

    private static void assertSanitizedFailure(int status, String response) throws IOException {
        var server = serveJson(OPERATIONS_PATH, status, response, new AtomicReference<>());
        try {
            var error = assertThrows(RuntimeUnavailableException.class,
                    () -> client(server).readRuntimeOperationsSnapshot(REQUEST));
            assertEquals("Runtime 运维快照暂不可用", error.getMessage());
            assertNull(error.getCause());
        } finally {
            server.stop(0);
        }
    }

    private static RuntimeClient client(HttpServer server) {
        return new RuntimeClient("http://127.0.0.1:" + server.getAddress().getPort(), SIGNER);
    }

    private static HttpServer serveJson(String path, int status, String response, AtomicReference<CapturedRequest> captured)
            throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            try {
                captured.set(new CapturedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                        exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes()));
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private record CapturedRequest(String method, String path, Headers headers, byte[] body) {
    }
}
