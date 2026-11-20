package com.propertyagent.server.agentbridge.modelsetting;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.shared.ServiceAuthSigner;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Component
public class AssistantModelRuntime {
    private static final String CHECK_PATH = "/internal/runtime/staff-assistant/model-check";
    private static final Logger log = LoggerFactory.getLogger(AssistantModelRuntime.class);

    private record Endpoint(RestClient model, RestClient profile) {}

    private record Drain(Endpoint endpoint, Instant cutoff) {}

    private final Endpoint primary;
    private final Drain drain;
    private final ServiceAuthSigner signer;
    private final JsonMapper json =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();

    public AssistantModelRuntime(String endpoint, ServiceAuthSigner signer) {
        this(endpoint, signer, "", "");
    }

    @Autowired
    public AssistantModelRuntime(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String endpoint,
            ServiceAuthSigner signer,
            @Value("${P017_DRAIN_RUNTIME_URL:}") String drainUrl,
            @Value("${P017_DRAIN_ACCEPTED_BEFORE:}") String cutoff) {
        var http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        primary = endpoint(http, endpoint);
        drain = configuredDrain(http, drainUrl, cutoff);
        this.signer = signer;
    }

    private static Endpoint endpoint(HttpClient http, String url) {
        return new Endpoint(client(http, url, 25), client(http, url, 3));
    }

    private static RestClient client(HttpClient http, String url, int timeoutSeconds) {
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    private static Drain configuredDrain(HttpClient http, String url, String cutoff) {
        if (url.isBlank() && cutoff.isBlank()) return null;
        try {
            URI uri = URI.create(url.strip());
            if (!("http".equalsIgnoreCase(uri.getScheme())
                            || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null
                    || uri.getRawQuery() != null) {
                throw new IllegalArgumentException();
            }
            return new Drain(endpoint(http, uri.toString()), Instant.parse(cutoff.strip()));
        } catch (IllegalArgumentException | DateTimeException e) {
            log.warn("assistant_drain_disabled reason=invalid_endpoint_or_cutoff");
            return null;
        }
    }

    record Receipt(String action, String deploymentFingerprint, AssistantFailure failure) {
        static Receipt ok(String action) {
            return new Receipt(action, null, null);
        }

        static Receipt verified(String action, String fingerprint) {
            return new Receipt(action, fingerprint, null);
        }

        static Receipt failed(AssistantFailure failure) {
            return new Receipt(null, null, failure);
        }
    }

    /** No supplier call; this signed request observes the profile of the serving Runtime. */
    public String deploymentProfile(String modelId) {
        return profile(primary, modelId, false).deploymentFingerprint();
    }

    private Receipt profile(Endpoint target, String modelId, boolean advice) {
        var request = json.createObjectNode().put("modelId", modelId);
        if (advice) request.put("purpose", "DISPATCH_ADVICE");
        return send(
                target.profile(),
                "/internal/runtime/staff-assistant/deployment-profile",
                request,
                body -> {
                    String fingerprint = body.path("deploymentFingerprint").asText("");
                    return body.isObject()
                                    && body.size() == 2
                                    && modelId.equals(body.path("modelId").asText())
                                    && validFingerprint(fingerprint)
                            ? Receipt.verified("PROFILE", fingerprint)
                            : Receipt.failed(AssistantFailure.RESULT_UNKNOWN);
                });
    }

    static boolean validFingerprint(String token) {
        return token != null && token.matches("[0-9a-f]{64}");
    }

    private enum Probe {
        CURRENT,
        LEGACY_CANDIDATE,
        CANDIDATE
    }

    public Receipt probe(UUID runId, String modelId, long revision, String fingerprint) {
        return probe(runId, modelId, revision, fingerprint, null);
    }

    public Receipt probe(
            UUID runId, String modelId, long revision, String fingerprint, Instant acceptedAt) {
        return invoke(
                CHECK_PATH,
                runId,
                modelId,
                revision,
                null,
                null,
                null,
                Probe.CURRENT,
                fingerprint,
                acceptedAt);
    }

    public Receipt checkCandidate(UUID runId, String modelId, long revision) {
        return invoke(
                CHECK_PATH,
                runId,
                modelId,
                revision,
                null,
                null,
                null,
                Probe.CANDIDATE,
                null,
                null);
    }

    /** Finish a candidate admitted before V41 without issuing a deployment proof. */
    public Receipt checkLegacyCandidate(UUID runId, String modelId, long revision) {
        return invoke(
                CHECK_PATH,
                runId,
                modelId,
                revision,
                null,
                null,
                null,
                Probe.LEGACY_CANDIDATE,
                null,
                null);
    }

    public Receipt decide(
            UUID runId,
            String modelId,
            long revision,
            String phase,
            Boolean observed,
            String permittedAction,
            String fingerprint) {
        return decide(
                runId, modelId, revision, phase, observed, permittedAction, fingerprint, null);
    }

    public Receipt decide(
            UUID runId,
            String modelId,
            long revision,
            String phase,
            Boolean observed,
            String permittedAction,
            String fingerprint,
            Instant acceptedAt) {
        return invoke(
                "/internal/runtime/staff-assistant/dispatch-advice/decision",
                runId,
                modelId,
                revision,
                phase,
                observed,
                permittedAction,
                Probe.CURRENT,
                fingerprint,
                acceptedAt);
    }

    private Receipt invoke(
            String path,
            UUID runId,
            String model,
            long revision,
            String phase,
            Boolean observed,
            String permittedAction,
            Probe probe,
            String fingerprint,
            Instant acceptedAt) {
        Endpoint target = primary;
        if (drain != null
                && fingerprint != null
                && acceptedAt != null
                && !Instant.now().isBefore(drain.cutoff())
                && !acceptedAt.isAfter(drain.cutoff())) {
            // A denied, missing or unverifiable primary policy cannot authorize an alternate route.
            boolean advice = phase != null;
            var current = profile(primary, model, advice);
            if (current.failure() != null) return failedPreflight(current);
            if (!fingerprint.equals(current.deploymentFingerprint())) {
                var previous = profile(drain.endpoint(), model, advice);
                if (previous.failure() != null) return failedPreflight(previous);
                if (!fingerprint.equals(previous.deploymentFingerprint())) {
                    return Receipt.failed(AssistantFailure.DEPLOYMENT_CHANGED);
                }
                target = drain.endpoint();
            }
        }
        var input =
                json.createObjectNode()
                        .put("runId", runId.toString())
                        .put("modelId", model)
                        .put("modelConfigRevision", revision);
        if (probe != Probe.CURRENT) input.put("purpose", "CANDIDATE_CHECK");
        boolean capture = probe == Probe.CANDIDATE;
        if (capture) input.put("captureDeployment", true);
        if (fingerprint != null) input.put("expectedDeploymentFingerprint", fingerprint);
        if (phase != null) input.put("phase", phase).put("permittedAction", permittedAction);
        if (observed != null) input.put("hasPendingAssignment", observed);
        return send(
                target.model(),
                path,
                input,
                payload -> {
                    if (!payload.isObject()
                            || payload.size() != (capture ? 5 : 4)
                            || !runId.toString().equals(payload.path("runId").asText())
                            || !model.equals(payload.path("modelId").asText())
                            || !payload.path("modelConfigRevision").isIntegralNumber()
                            || !payload.path("modelConfigRevision").canConvertToLong()
                            || payload.path("modelConfigRevision").longValue() != revision) {
                        return Receipt.failed(AssistantFailure.RESULT_UNKNOWN);
                    }
                    String result = payload.path(phase == null ? "status" : "action").asText("");
                    if (!(phase == null ? "SUCCEEDED" : permittedAction).equals(result)) {
                        return Receipt.failed(AssistantFailure.INVALID_MODEL_OUTPUT);
                    }
                    if (!capture) return Receipt.ok(result);
                    var verified = payload.path("deploymentFingerprint").asText("");
                    return validFingerprint(verified)
                            ? Receipt.verified(result, verified)
                            : Receipt.failed(AssistantFailure.RESULT_UNKNOWN);
                });
    }

    private static Receipt failedPreflight(Receipt response) {
        // No supplier request has been sent. A lost profile reply is a read dependency failure.
        return response.failure() == AssistantFailure.RESULT_UNKNOWN
                ? Receipt.failed(AssistantFailure.SERVICE_UNAVAILABLE)
                : response;
    }

    private Receipt send(
            RestClient client,
            String path,
            com.fasterxml.jackson.databind.node.ObjectNode input,
            java.util.function.Function<com.fasterxml.jackson.databind.JsonNode, Receipt>
                    validate) {
        try {
            byte[] body = json.writeValueAsBytes(input);
            return client.post()
                    .uri(path)
                    .headers(headers -> headers.setAll(signer.sign("POST", path, body)))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange(
                            (sent, received) -> {
                                byte[] bytes = received.getBody().readNBytes(4097);
                                if (bytes.length > 4096)
                                    return Receipt.failed(AssistantFailure.RESULT_UNKNOWN);
                                var payload = json.readTree(bytes);
                                if (received.getStatusCode().value() != 200) {
                                    if (received.getStatusCode().value() == 401
                                            || received.getStatusCode().value() == 403)
                                        return Receipt.failed(AssistantFailure.POLICY_DENIED);
                                    return Receipt.failed(
                                            AssistantFailure.runtimeCode(
                                                    payload == null
                                                            ? ""
                                                            : payload.path("code").asText("")));
                                }
                                return payload == null
                                        ? Receipt.failed(AssistantFailure.RESULT_UNKNOWN)
                                        : validate.apply(payload);
                            });
        } catch (IOException | org.springframework.web.client.RestClientException error) {
            return Receipt.failed(AssistantFailure.RESULT_UNKNOWN);
        }
    }
}
