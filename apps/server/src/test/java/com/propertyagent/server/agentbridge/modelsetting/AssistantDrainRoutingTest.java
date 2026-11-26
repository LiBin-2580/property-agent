package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

class AssistantDrainRoutingTest {
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);
    private static final String MODEL = "deepseek-flash";
    private static final Instant CUTOFF = Instant.now().minusSeconds(600);
    private final ObjectMapper json = new ObjectMapper();
    private final ServiceAuthSigner signer = new ServiceAuthSigner("test-fixture-only");

    @Test
    void oldPinnedAdmissionUsesMatchingDrainAndRechecksForTheSecondPhase() throws Exception {
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, CUTOFF.toString())) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            var id = UUID.randomUUID();
            assertEquals(
                    "SUCCEEDED", runtime.probe(id, MODEL, 1, A, CUTOFF.minusSeconds(1)).action());
            assertEquals(List.of("profile"), primary.requests);
            assertEquals(List.of("profile", "probe"), drain.requests);
            assertEquals(
                    "LIST_CANDIDATES",
                    runtime.decide(
                                    id,
                                    MODEL,
                                    1,
                                    "SELECT_NEXT",
                                    true,
                                    "LIST_CANDIDATES",
                                    A,
                                    CUTOFF.minusSeconds(1))
                            .action());
            assertEquals(List.of("profile", "advice-profile"), primary.requests);
            assertEquals(List.of("profile", "probe", "advice-profile", "decision"), drain.requests);
        }
    }

    @Test
    void onlyPinnedAdmissionsAtOrBeforeTheConfiguredCutoffAreDrainable() throws Exception {
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, CUTOFF.toString())) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            assertEquals(
                    "SUCCEEDED", runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF).action());
            assertEquals(
                    AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.plusMillis(1)).failure());
            assertEquals(
                    "SUCCEEDED", runtime.probe(UUID.randomUUID(), MODEL, 1, null, CUTOFF).action());
            assertEquals(
                    B, runtime.checkCandidate(UUID.randomUUID(), MODEL, 1).deploymentFingerprint());
            assertEquals(
                    "SUCCEEDED",
                    runtime.checkLegacyCandidate(UUID.randomUUID(), MODEL, 1).action());
            assertEquals(B, runtime.deploymentProfile(MODEL));
            assertEquals(List.of("profile", "probe"), drain.requests);
            assertEquals(
                    List.of("profile", "probe", "probe", "probe", "probe", "profile"),
                    primary.requests);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid", "2026-11-20T10:00:00"})
    void missingOrAmbiguousCutoffDisablesDrain(String invalidCutoff) throws Exception {
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, invalidCutoff)) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            assertEquals(
                    AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.minusSeconds(1))
                            .failure());
            assertEquals(List.of("probe"), primary.requests);
            assertTrue(drain.requests.isEmpty());
        }
    }

    @Test
    void aFutureCutoffCannotEnableAnEarlyOrIndefiniteFallback() throws Exception {
        var future = Instant.now().plusSeconds(3600);
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, future.toString())) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            assertEquals(AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF).failure());
            assertEquals(List.of("probe"), primary.requests);
            assertTrue(drain.requests.isEmpty());
        }
    }

    @Test
    void deniedRevokedOrUnknownPrimaryNeverRoutesToDrain() throws Exception {
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, CUTOFF.toString())) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            primary.profileError = "POLICY_DENIED";
            assertEquals(
                    AssistantFailure.POLICY_DENIED,
                    runtime.decide(
                                    UUID.randomUUID(),
                                    MODEL,
                                    1,
                                    "SELECT_NEXT",
                                    true,
                                    "LIST_CANDIDATES",
                                    A,
                                    CUTOFF.minusSeconds(1))
                            .failure());
            primary.profileError = "MODEL_UNAVAILABLE";
            assertEquals(
                    AssistantFailure.MODEL_UNAVAILABLE,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.minusSeconds(1))
                            .failure());
            primary.profileError = "MALFORMED";
            assertEquals(
                    AssistantFailure.SERVICE_UNAVAILABLE,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.minusSeconds(1))
                            .failure());
            assertEquals(List.of("advice-profile", "profile", "profile"), primary.requests);
            assertTrue(drain.requests.isEmpty());
        }
    }

    @Test
    void changedOrLostFinalReceiptNeverSendsToASecondInstance() throws Exception {
        try (var primary = new RuntimeStub(B);
                var drain = new RuntimeStub(A);
                var spring = configured(primary, drain, CUTOFF.toString())) {
            var runtime = spring.getBean(AssistantModelRuntime.class);
            primary.sendError = "RESULT_UNKNOWN";
            assertEquals(
                    AssistantFailure.RESULT_UNKNOWN,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, B, CUTOFF.minusSeconds(1))
                            .failure());
            assertEquals(List.of("profile", "probe"), primary.requests);
            assertTrue(drain.requests.isEmpty());
            drain.sendError = "DEPLOYMENT_CHANGED";
            assertEquals(
                    AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.minusSeconds(1))
                            .failure());
            assertEquals(List.of("profile", "probe", "profile"), primary.requests);
            assertEquals(List.of("profile", "probe"), drain.requests);
            drain.profile = B;
            assertEquals(
                    AssistantFailure.DEPLOYMENT_CHANGED,
                    runtime.probe(UUID.randomUUID(), MODEL, 1, A, CUTOFF.minusSeconds(1))
                            .failure());
            assertEquals(List.of("profile", "probe", "profile"), drain.requests);
        }
    }

    private AnnotationConfigApplicationContext configured(
            RuntimeStub primary, RuntimeStub drain, String cutoff) {
        var spring = new AnnotationConfigApplicationContext();
        spring.getEnvironment()
                .getPropertySources()
                .addFirst(
                        new MapPropertySource(
                                "rollout",
                                Map.of(
                                        "agent-runtime.url",
                                        primary.url(),
                                        "P017_DRAIN_RUNTIME_URL",
                                        drain.url(),
                                        "P017_DRAIN_ACCEPTED_BEFORE",
                                        cutoff)));
        spring.registerBean(ServiceAuthSigner.class, () -> signer);
        spring.register(AssistantModelRuntime.class);
        spring.refresh();
        return spring;
    }

    private final class RuntimeStub implements AutoCloseable {
        private final HttpServer server =
                HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        private final List<String> requests = new CopyOnWriteArrayList<>();
        private volatile String profile, profileError, sendError;
        private volatile Throwable handlerError;

        RuntimeStub(String profile) throws IOException {
            this.profile = profile;
            server.createContext("/internal/runtime/staff-assistant/", this::reply);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void reply(HttpExchange exchange) {
            try (exchange) {
                byte[] bytes = exchange.getRequestBody().readAllBytes();
                var path = exchange.getRequestURI().getPath();
                var headers = exchange.getRequestHeaders();
                signer.signWithFixedParams(
                                "POST",
                                path,
                                bytes,
                                Long.parseLong(headers.getFirst("X-Timestamp")),
                                headers.getFirst("X-Nonce"))
                        .forEach((key, value) -> assertEquals(value, headers.getFirst(key)));
                var input = json.readTree(bytes);
                var output = json.createObjectNode();
                int status = 200;
                if (path.endsWith("/deployment-profile")) {
                    boolean advice = input.has("purpose");
                    requests.add(advice ? "advice-profile" : "profile");
                    if (advice) assertEquals("DISPATCH_ADVICE", input.path("purpose").asText());
                    assertFalse(input.has("hasPendingAssignment"));
                    if ("MALFORMED".equals(profileError)) output.put("modelId", MODEL);
                    else if (profileError != null) {
                        status = "POLICY_DENIED".equals(profileError) ? 403 : 503;
                        output.put("code", profileError);
                    } else output.put("modelId", MODEL).put("deploymentFingerprint", profile);
                } else {
                    boolean decision = path.endsWith("/decision");
                    requests.add(decision ? "decision" : "probe");
                    if (sendError != null) {
                        if ("RESULT_UNKNOWN".equals(sendError))
                            return; // Physical POST reached the target; drop its ACK.
                        status = 409;
                        output.put("code", sendError);
                    } else if (input.has("expectedDeploymentFingerprint")
                            && !profile.equals(
                                    input.path("expectedDeploymentFingerprint").asText())) {
                        status = 409;
                        output.put("code", "DEPLOYMENT_CHANGED");
                    } else {
                        output.set("runId", input.get("runId"));
                        output.set("modelId", input.get("modelId"));
                        output.set("modelConfigRevision", input.get("modelConfigRevision"));
                        if (decision) output.set("action", input.get("permittedAction"));
                        else output.put("status", "SUCCEEDED");
                        if (input.path("captureDeployment").asBoolean(false))
                            output.put("deploymentFingerprint", profile);
                    }
                }
                var response = json.writeValueAsBytes(output);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            } catch (Throwable error) {
                handlerError = error;
            }
        }

        @Override
        public void close() {
            server.stop(0);
            assertNull(handlerError);
        }
    }
}
