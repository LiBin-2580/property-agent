package com.propertyagent.server.agentbridge.modelsetting;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Read-only view of the Runtime's local model readiness snapshot.
 *
 * <p>The Runtime endpoint is intentionally unauthenticated but exposes no secret: only a host
 * name, capability flags, an opaque deployment fingerprint and a stable failure code. This client
 * validates every field before it reaches the browser and never returns the configured URL or key.
 */
@Component
public class AssistantModelRuntimeStatusClient {
    private static final Logger log =
            LoggerFactory.getLogger(AssistantModelRuntimeStatusClient.class);
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9._-]{1,80}");
    private static final Pattern FINGERPRINT = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.:-]{1,253}");
    private static final Pattern FAILURE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Set<String> STATUSES = Set.of("ok", "degraded");
    private static final Set<String> CHECKPOINTS = Set.of("ok", "unavailable");
    private static final Set<String> STATES = Set.of("ACTIVE", "DRAINING", "REVOKED");
    private static final int MAX_OUTPUT_TOKENS = 2147483647;

    private final HttpClient http;
    private final URI endpoint;
    private final JsonMapper json =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();

    public AssistantModelRuntimeStatusClient(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String runtimeUrl) {
        http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        endpoint = readyz(runtimeUrl);
    }

    public enum Availability {
        AVAILABLE,
        UNAVAILABLE
    }

    public record ModelStatus(
            String configuredModel,
            boolean catalogMatch,
            String state,
            boolean supportsTools,
            Integer maxOutputTokens,
            String deploymentFingerprint,
            boolean keyConfigured,
            String gatewayHost,
            boolean gatewayEnabled,
            String failureCode) {}

    public record RuntimeStatus(
            Availability availability,
            String status,
            String checkpoint,
            Instant checkedAt,
            ModelStatus model) {}

    public RuntimeStatus read() {
        if (endpoint == null) return unavailable("RUNTIME_ENDPOINT_INVALID");
        try {
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            var response =
                    http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200 && response.statusCode() != 503)
                return unavailable("RUNTIME_UNAVAILABLE");
            return parse(response.statusCode(), response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return unavailable("RUNTIME_UNAVAILABLE");
        } catch (IOException | RuntimeException failure) {
            // Never log the endpoint or response body: both can contain deployment details.
            log.warn(
                    "assistant_model_readiness_unavailable type={}",
                    failure.getClass().getSimpleName());
            return unavailable("RUNTIME_UNAVAILABLE");
        }
    }

    private RuntimeStatus parse(int statusCode, String body) {
        try {
            JsonNode root = json.readValue(body, JsonNode.class);
            if (root == null || !root.isObject()) return invalid();
            String status = requiredText(root, "status");
            String checkpoint = requiredText(root, "checkpoint");
            if (!STATUSES.contains(status) || !CHECKPOINTS.contains(checkpoint)) return invalid();
            if ((statusCode == 200) != "ok".equals(status)) return invalid();
            Instant checkedAt = requiredInstant(root, "checkedAt");
            JsonNode model = root.get("model");
            if (model == null || !model.isObject()) return invalid();
            String configuredModel = optionalText(model, "configuredModel", MODEL);
            Boolean catalogMatch = optionalBoolean(model, "catalogMatch");
            String state = optionalText(model, "state", null);
            if (state != null && !STATES.contains(state)) return invalid();
            Boolean supportsTools = optionalBoolean(model, "supportsTools");
            Integer maxOutputTokens = optionalInt(model, "maxOutputTokens");
            String fingerprint = optionalText(model, "deploymentFingerprint", FINGERPRINT);
            Boolean keyConfigured = optionalBoolean(model, "keyConfigured");
            String gatewayHost = optionalText(model, "gatewayHost", HOST);
            Boolean gatewayEnabled = optionalBoolean(model, "gatewayEnabled");
            String failureCode = optionalText(model, "failureCode", FAILURE);
            if (catalogMatch == null || supportsTools == null || keyConfigured == null)
                return invalid();
            if (gatewayEnabled == null) gatewayEnabled = true;
            return new RuntimeStatus(
                    Availability.AVAILABLE,
                    status,
                    checkpoint,
                    checkedAt,
                    new ModelStatus(
                            configuredModel,
                            catalogMatch,
                            state,
                            supportsTools,
                            maxOutputTokens,
                            fingerprint,
                            keyConfigured,
                            gatewayHost,
                            gatewayEnabled,
                            failureCode));
        } catch (IOException | RuntimeException invalid) {
            return invalid();
        }
    }

    private RuntimeStatus invalid() {
        return unavailable("RUNTIME_STATUS_INVALID");
    }

    private static RuntimeStatus unavailable(String failureCode) {
        return new RuntimeStatus(
                Availability.UNAVAILABLE,
                "degraded",
                "unavailable",
                Instant.now(),
                new ModelStatus(null, false, null, false, null, null, false, null, true, failureCode));
    }

    private static String requiredText(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isTextual()) throw new IllegalArgumentException(field);
        String text = value.textValue();
        if (text.isEmpty() || text.length() > 64) throw new IllegalArgumentException(field);
        return text;
    }

    private static Instant requiredInstant(JsonNode node, String field) {
        try {
            return Instant.parse(requiredText(node, field));
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException(field, invalid);
        }
    }

    private static String optionalText(JsonNode node, String field, Pattern pattern) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw new IllegalArgumentException(field);
        String text = value.textValue();
        if (text.isEmpty() || text.length() > 253) throw new IllegalArgumentException(field);
        if (pattern != null && !pattern.matcher(text).matches())
            throw new IllegalArgumentException(field);
        return text;
    }

    private static Boolean optionalBoolean(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isBoolean()) throw new IllegalArgumentException(field);
        return value.booleanValue();
    }

    private static Integer optionalInt(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt())
            throw new IllegalArgumentException(field);
        int number = value.intValue();
        if (number < 1 || number > MAX_OUTPUT_TOKENS) throw new IllegalArgumentException(field);
        return number;
    }

    private static URI readyz(String runtimeUrl) {
        if (runtimeUrl == null) return null;
        String base = runtimeUrl.strip();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) return null;
        try {
            URI uri = URI.create(base);
            if (!("http".equalsIgnoreCase(uri.getScheme())
                            || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) return null;
            return URI.create(base + "/readyz");
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
