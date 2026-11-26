package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

class AssistantModelRuntimeStatusClientTest {
    private static final String STAMP = "a".repeat(64);

    @Test
    void readsHealthySnapshotFromReadyz() throws Exception {
        var body = snapshot("ok", "ok", "ACTIVE", null);
        var request = new AtomicReference<String>();
        var server = server(body.toString(), 200, request);
        try {
            var status = new AssistantModelRuntimeStatusClient(url(server)).read();

            assertEquals("GET", request.get());
            assertEquals(
                    AssistantModelRuntimeStatusClient.Availability.AVAILABLE,
                    status.availability());
            assertEquals("ok", status.status());
            assertEquals("ok", status.checkpoint());
            assertEquals(Instant.parse("2026-11-23T10:00:00Z"), status.checkedAt());
            assertEquals("deepseek-flash", status.model().configuredModel());
            assertTrue(status.model().catalogMatch());
            assertEquals("ACTIVE", status.model().state());
            assertTrue(status.model().supportsTools());
            assertEquals(8192, status.model().maxOutputTokens());
            assertEquals(STAMP, status.model().deploymentFingerprint());
            assertTrue(status.model().keyConfigured());
            assertEquals("api.deepseek.com", status.model().gatewayHost());
            assertTrue(status.model().gatewayEnabled());
            assertNull(status.model().failureCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readsDegradedSnapshotFrom503() throws Exception {
        var body = snapshot("degraded", "unavailable", "ACTIVE", "MISSING_API_KEY");
        var server = server(body.toString(), 503, new AtomicReference<>());
        try {
            var status = new AssistantModelRuntimeStatusClient(url(server)).read();

            assertEquals(
                    AssistantModelRuntimeStatusClient.Availability.AVAILABLE,
                    status.availability());
            assertEquals("degraded", status.status());
            assertEquals("unavailable", status.checkpoint());
            assertEquals("MISSING_API_KEY", status.model().failureCode());
            assertFalse(status.model().keyConfigured());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsInvalidFingerprintInsteadOfExposingIt() throws Exception {
        var body = snapshot("ok", "ok", "ACTIVE", null);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .put("deploymentFingerprint", "not-a-fingerprint");
        var server = server(body.toString(), 200, new AtomicReference<>());
        try {
            var status = new AssistantModelRuntimeStatusClient(url(server)).read();

            assertEquals(
                    AssistantModelRuntimeStatusClient.Availability.UNAVAILABLE,
                    status.availability());
            assertEquals("RUNTIME_STATUS_INVALID", status.model().failureCode());
            assertNull(status.model().deploymentFingerprint());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readsIntentionalGatewayDisableWithoutBlockingReadiness() throws Exception {
        var body = snapshot("ok", "ok", "ACTIVE", null);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .put("gatewayEnabled", false);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .put("catalogMatch", false);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .putNull("state");
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .put("supportsTools", false);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .putNull("maxOutputTokens");
        ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("model"))
                .putNull("deploymentFingerprint");
        var server = server(body.toString(), 200, new AtomicReference<>());
        try {
            var status = new AssistantModelRuntimeStatusClient(url(server)).read();

            assertEquals("ok", status.status());
            assertFalse(status.model().gatewayEnabled());
            assertNull(status.model().failureCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsStatusAndHttpCodeMismatch() throws Exception {
        var server = server(snapshot("degraded", "ok", "ACTIVE", null).toString(), 200,
                new AtomicReference<>());
        try {
            var status = new AssistantModelRuntimeStatusClient(url(server)).read();

            assertEquals("RUNTIME_STATUS_INVALID", status.model().failureCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void returnsUnavailableForInvalidEndpoint() {
        var status = new AssistantModelRuntimeStatusClient("file:///tmp/runtime").read();

        assertEquals(
                AssistantModelRuntimeStatusClient.Availability.UNAVAILABLE,
                status.availability());
        assertEquals("RUNTIME_ENDPOINT_INVALID", status.model().failureCode());
    }

    @Test
    void returnsUnavailableWhenRuntimeIsNotReachable() {
        var status = new AssistantModelRuntimeStatusClient("http://127.0.0.1:1").read();

        assertEquals(
                AssistantModelRuntimeStatusClient.Availability.UNAVAILABLE,
                status.availability());
        assertEquals("RUNTIME_UNAVAILABLE", status.model().failureCode());
    }

    private static com.fasterxml.jackson.databind.node.ObjectNode snapshot(
            String status, String checkpoint, String state, String failure) {
        var mapper = new ObjectMapper();
        var body = mapper.createObjectNode();
        body.put("service", "agent-runtime");
        body.put("version", "0.2.0");
        body.put("status", status);
        body.put("checkpoint", checkpoint);
        body.put("checkedAt", "2026-11-23T10:00:00Z");
        var model = body.putObject("model");
        model.put("configuredModel", "deepseek-flash");
        model.put("catalogMatch", true);
        model.put("state", state);
        model.put("supportsTools", true);
        model.put("maxOutputTokens", 8192);
        model.put("deploymentFingerprint", "MISSING_API_KEY".equals(failure) ? null : STAMP);
        model.put("keyConfigured", !"MISSING_API_KEY".equals(failure));
        model.put("gatewayHost", "api.deepseek.com");
        model.put("gatewayEnabled", true);
        if (failure == null) model.putNull("failureCode");
        else model.put("failureCode", failure);
        return body;
    }

    private static HttpServer server(
            String body, int code, AtomicReference<String> request) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/readyz",
                exchange -> {
                    try (exchange) {
                        request.set(exchange.getRequestMethod());
                        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(code, bytes.length);
                        exchange.getResponseBody().write(bytes);
                    }
                });
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
