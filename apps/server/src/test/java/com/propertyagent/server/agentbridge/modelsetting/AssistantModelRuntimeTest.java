package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class AssistantModelRuntimeTest {
    @Test
    void workingDeploymentProofUsesSignedProfileAndGuardsActualSend() throws Exception {
        var signer = new ServiceAuthSigner("fixture-secret");
        var mapper = new ObjectMapper();
        String model = "deepseek-fixture", stamp = "b".repeat(64);
        String profile = "/internal/runtime/staff-assistant/deployment-profile";
        String check = "/internal/runtime/staff-assistant/model-check";
        var calls = new AtomicInteger();
        var problem = new AtomicReference<Throwable>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        for (var path : java.util.List.of(profile, check)) {
            server.createContext(
                    path,
                    exchange -> {
                        try (exchange) {
                            byte[] bytes = exchange.getRequestBody().readAllBytes();
                            var headers = exchange.getRequestHeaders();
                            signer.signWithFixedParams(
                                            "POST",
                                            path,
                                            bytes,
                                            Long.parseLong(headers.getFirst("X-Timestamp")),
                                            headers.getFirst("X-Nonce"))
                                    .forEach(
                                            (key, value) ->
                                                    assertEquals(value, headers.getFirst(key)));
                            var body = mapper.readTree(bytes);
                            assertEquals(model, body.get("modelId").asText());
                            var reply = mapper.createObjectNode();
                            int code;
                            if (path.equals(profile)) {
                                assertEquals(1, body.size());
                                reply.put("modelId", model).put("deploymentFingerprint", stamp);
                                code = 200;
                            } else {
                                assertEquals(
                                        stamp, body.get("expectedDeploymentFingerprint").asText());
                                reply.put("code", "DEPLOYMENT_CHANGED");
                                code = 409;
                            }
                            calls.incrementAndGet();
                            byte[] out = mapper.writeValueAsBytes(reply);
                            exchange.sendResponseHeaders(code, out.length);
                            exchange.getResponseBody().write(out);
                        } catch (Throwable error) {
                            problem.set(error);
                        }
                    });
        }
        server.start();
        try {
            var runtime =
                    new AssistantModelRuntime(
                            "http://127.0.0.1:" + server.getAddress().getPort(), signer);
            assertEquals(stamp, runtime.deploymentProfile(model));
            assertEquals(
                    AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), model, 2, stamp).failure());
            assertNull(problem.get());
            assertEquals(2, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void candidateProbeSignsItsFixedToolPurpose() throws Exception {
        var signer = new ServiceAuthSigner("fixture-secret");
        var mapper = new ObjectMapper();
        var id = UUID.randomUUID();
        String path = "/internal/runtime/staff-assistant/model-check";
        var wire = new AtomicReference<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                path,
                exchange -> {
                    try (exchange) {
                        var bytes = exchange.getRequestBody().readAllBytes();
                        var signedHeaders = exchange.getRequestHeaders();
                        var expected =
                                signer.signWithFixedParams(
                                        "POST",
                                        path,
                                        bytes,
                                        Long.parseLong(signedHeaders.getFirst("X-Timestamp")),
                                        signedHeaders.getFirst("X-Nonce"));
                        expected.forEach((k, v) -> assertEquals(v, signedHeaders.getFirst(k)));
                        wire.set(mapper.readTree(bytes));
                        var receipt =
                                mapper.createObjectNode()
                                        .put("runId", id.toString())
                                        .put("modelId", "deepseek-fixture")
                                        .put("modelConfigRevision", 3)
                                        .put("status", "SUCCEEDED");
                        if (wire.get().has("captureDeployment"))
                            receipt.put("deploymentFingerprint", "a".repeat(64));
                        byte[] body = mapper.writeValueAsBytes(receipt);
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    }
                });
        server.start();
        try {
            var client =
                    new AssistantModelRuntime(
                            "http://127.0.0.1:" + server.getAddress().getPort(), signer);
            assertNull(client.checkCandidate(id, "deepseek-fixture", 3).failure());
            assertEquals(5, wire.get().size());
            assertTrue(wire.get().get("captureDeployment").asBoolean());
            assertEquals("CANDIDATE_CHECK", wire.get().get("purpose").asText());
            var legacy = client.checkLegacyCandidate(id, "deepseek-fixture", 3);
            assertNull(legacy.failure());
            assertNull(legacy.deploymentFingerprint());
            assertEquals(4, wire.get().size());
            assertFalse(wire.get().has("captureDeployment"));
            assertEquals("CANDIDATE_CHECK", wire.get().get("purpose").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void signedDecisionsSendOnlyBindingPhaseAndApprovedBoolean() throws Exception {
        var signer = new ServiceAuthSigner("fixture-secret");
        var mapper = new ObjectMapper();
        var id = UUID.randomUUID();
        String path = "/internal/runtime/staff-assistant/dispatch-advice/decision";
        var received = new ArrayList<JsonNode>();
        var errors = new AtomicReference<Throwable>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                path,
                exchange -> {
                    try (exchange) {
                        byte[] body = exchange.getRequestBody().readAllBytes();
                        var headers = exchange.getRequestHeaders();
                        signer.signWithFixedParams(
                                        "POST",
                                        path,
                                        body,
                                        Long.parseLong(headers.getFirst("X-Timestamp")),
                                        headers.getFirst("X-Nonce"))
                                .forEach((k, v) -> assertEquals(v, headers.getFirst(k)));
                        var request = mapper.readTree(body);
                        received.add(request);
                        assertEquals(id.toString(), request.get("runId").asText());
                        assertEquals("deepseek-flash", request.get("modelId").asText());
                        assertEquals(7, request.get("modelConfigRevision").asInt());
                        assertEquals(received.size() == 1 ? 5 : 6, request.size());
                        assertEquals(
                                received.size() == 1 ? "CHECK_PENDING" : "LIST_CANDIDATES",
                                request.get("permittedAction").asText());
                        if (received.size() == 1) assertFalse(request.has("hasPendingAssignment"));
                        else assertTrue(request.get("hasPendingAssignment").asBoolean());
                        int status = received.size() < 3 ? 200 : 503;
                        var reply =
                                status == 200
                                        ? mapper.createObjectNode()
                                                .put("runId", id.toString())
                                                .put("modelId", "deepseek-flash")
                                                .put("modelConfigRevision", 7)
                                                .put(
                                                        "action",
                                                        received.size() == 1
                                                                ? "CHECK_PENDING"
                                                                : "LIST_CANDIDATES")
                                        : mapper.createObjectNode().put("code", "AUTHENTICATION");
                        byte[] bytes = mapper.writeValueAsBytes(reply);
                        exchange.sendResponseHeaders(status, bytes.length);
                        exchange.getResponseBody().write(bytes);
                    } catch (Throwable e) {
                        errors.set(e);
                    }
                });
        server.start();
        try {
            var client =
                    new AssistantModelRuntime(
                            "http://127.0.0.1:" + server.getAddress().getPort(), signer);
            assertEquals(
                    "CHECK_PENDING",
                    client.decide(
                                    id,
                                    "deepseek-flash",
                                    7,
                                    "CHECK_PENDING",
                                    null,
                                    "CHECK_PENDING",
                                    null)
                            .action());
            assertEquals(
                    "LIST_CANDIDATES",
                    client.decide(
                                    id,
                                    "deepseek-flash",
                                    7,
                                    "SELECT_NEXT",
                                    true,
                                    "LIST_CANDIDATES",
                                    null)
                            .action());
            assertEquals(
                    AssistantFailure.PROVIDER_AUTH,
                    client.decide(
                                    id,
                                    "deepseek-flash",
                                    7,
                                    "SELECT_NEXT",
                                    true,
                                    "LIST_CANDIDATES",
                                    null)
                            .failure());
            assertNull(errors.get());
            assertEquals(3, received.size());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"status\":\"FAILED\",\"status\":\"SUCCEEDED\"}",
                "\"status\":\"SUCCEEDED\"} {\"status\":\"FAILED\"}"
            })
    void rejectsAmbiguousReceiptsWithoutRepeatingRequest(String ending) throws Exception {
        var runId = UUID.randomUUID();
        byte[] receipt =
                ("""
                 {"runId":"%s","modelId":"deepseek-flash","modelConfigRevision":1,%s
                 """
                                .formatted(runId, ending))
                        .getBytes(StandardCharsets.UTF_8);
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/internal/runtime/staff-assistant/model-check",
                exchange -> {
                    calls.incrementAndGet();
                    try (exchange) {
                        exchange.getRequestBody().readAllBytes();
                        exchange.sendResponseHeaders(200, receipt.length);
                        exchange.getResponseBody().write(receipt);
                    }
                });
        server.start();
        try {
            var runtime =
                    new AssistantModelRuntime(
                            "http://127.0.0.1:" + server.getAddress().getPort(),
                            new ServiceAuthSigner("fixture-secret"));
            assertNotNull(runtime.probe(runId, "deepseek-flash", 1, null).failure());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void signedWireCarriesOnlyRunAndBindingAndChecksReturnedBinding() throws Exception {
        var signer = new ServiceAuthSigner("fixture-secret");
        var json = new ObjectMapper();
        var received = new ArrayList<JsonNode>();
        var error = new AtomicReference<Throwable>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var path = "/internal/runtime/staff-assistant/model-check";
        server.createContext(
                path,
                exchange -> {
                    try {
                        byte[] body = exchange.getRequestBody().readAllBytes();
                        var h = exchange.getRequestHeaders();
                        var expected =
                                signer.signWithFixedParams(
                                        "POST",
                                        path,
                                        body,
                                        Long.parseLong(h.getFirst("X-Timestamp")),
                                        h.getFirst("X-Nonce"));
                        expected.forEach((k, v) -> assertEquals(v, h.getFirst(k)));
                        var request = json.readTree(body);
                        assertEquals(3, request.size());
                        received.add(request);
                        var out =
                                json.createObjectNode()
                                        .put("runId", request.path("runId").asText())
                                        .put(
                                                "modelId",
                                                received.size() == 1
                                                        ? request.path("modelId").asText()
                                                        : "deepseek-flash")
                                        .put(
                                                "modelConfigRevision",
                                                request.path("modelConfigRevision").asLong())
                                        .put("status", "SUCCEEDED");
                        byte[] response = json.writeValueAsBytes(out);
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    } catch (Throwable ex) {
                        error.set(ex);
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        try {
            var runtime =
                    new AssistantModelRuntime(
                            "http://127.0.0.1:" + server.getAddress().getPort(), signer);
            var first = UUID.randomUUID();
            var second = UUID.randomUUID();
            assertNull(runtime.probe(first, "deepseek-flash", 1, null).failure());
            assertNotNull(runtime.probe(second, "deepseek-fixture", 2, null).failure());
            assertNull(error.get());
            assertEquals("deepseek-fixture", received.get(1).get("modelId").asText());
            assertEquals(2, received.size());
        } finally {
            server.stop(0);
        }
    }
}
