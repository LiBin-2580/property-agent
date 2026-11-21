package com.propertyagent.server.agentbridge.queryloop;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.shared.ServiceAuthSigner;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Signed transport only; supplier decisions and business reads live at their respective boundaries.
 */
@Component
public class StaffQueryLoopClient {
    private static final String TURNS = "/internal/runtime/staff-assistant/query-loop/turns";
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private final ServiceAuthSigner signer;
    private final RestClient client;
    private final JsonMapper json =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .build();

    public StaffQueryLoopClient(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String url,
            ServiceAuthSigner signer) {
        this.signer = signer;
        var http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public record Launch(
            UUID turnId,
            UUID tenantId,
            UUID communityId,
            UUID actorId,
            String role,
            String question,
            String modelId,
            long modelConfigRevision,
            String deploymentFingerprint,
            String catalogVersion,
            String catalogDigest,
            FinanceChatService.Filters sourceFilters,
            LocalDate asOfDate) {
        public Launch pinned(String fingerprint) {
            return new Launch(
                    turnId,
                    tenantId,
                    communityId,
                    actorId,
                    role,
                    question,
                    modelId,
                    modelConfigRevision,
                    fingerprint,
                    catalogVersion,
                    catalogDigest,
                    sourceFilters,
                    asOfDate);
        }
    }

    public record Step(
            int stepNo,
            String toolId,
            String argsDigest,
            String status,
            int durationMs,
            String promptVersion) {}

    public record Progress(
            UUID turnId,
            String status,
            List<Step> steps,
            int modelCalls,
            String answer,
            String failureCode,
            StaffUnpaidQuery.Result unpaidResult) {}

    public static class RemoteFailure extends RuntimeException {
        private final String code;
        private final boolean definite;

        public RemoteFailure(String code, boolean definite) {
            super(code);
            this.code = code;
            this.definite = definite;
        }

        public String code() {
            return code;
        }

        public boolean definite() {
            return definite;
        }
    }

    private record Response(int status, JsonNode payload) {}

    private Response send(HttpMethod method, String path, JsonNode data) {
        try {
            byte[] body = data == null ? new byte[0] : json.writeValueAsBytes(data);
            var req =
                    client.method(method)
                            .uri(path)
                            .headers(h -> h.setAll(signer.sign(method.name(), path, body)));
            if (data != null) req.contentType(MediaType.APPLICATION_JSON).body(body);
            return req.exchange(
                    (sent, received) -> {
                        byte[] bytes = received.getBody().readNBytes(131073);
                        if (bytes.length > 131072)
                            throw new RemoteFailure("INVALID_PROGRESS", false);
                        return new Response(
                                received.getStatusCode().value(),
                                bytes.length == 0 ? json.createObjectNode() : json.readTree(bytes));
                    });
        } catch (RemoteFailure f) {
            throw f;
        } catch (Exception f) {
            throw new RemoteFailure("RUNTIME_UNAVAILABLE", false);
        }
    }

    private static String failure(Response r) {
        String code = r.payload() == null ? "" : r.payload().path("code").asText("");
        return switch (code) {
            case "DEPLOYMENT_CHANGED",
                    "POLICY_DENIED",
                    "MODEL_UNAVAILABLE",
                    "SERVICE_UNAVAILABLE",
                    "RATE_LIMITED" ->
                    code;
            default -> "RUNTIME_UNAVAILABLE";
        };
    }

    public String profile(String model) {
        var q = json.createObjectNode().put("modelId", model).put("purpose", "QUERY_LOOP");
        var r = send(HttpMethod.POST, "/internal/runtime/staff-assistant/deployment-profile", q);
        if (r.status() != 200) throw new RemoteFailure(failure(r), true);
        String fp = r.payload().path("deploymentFingerprint").asText("");
        if (!HASH.matcher(fp).matches() || !model.equals(r.payload().path("modelId").asText()))
            throw new RemoteFailure("INVALID_PROGRESS", true);
        return fp;
    }

    public void start(Launch launch) {
        var q =
                json.createObjectNode()
                        .put("turnId", launch.turnId().toString())
                        .put("tenantId", launch.tenantId().toString())
                        .put("communityId", launch.communityId().toString())
                        .put("actorId", launch.actorId().toString())
                        .put("role", launch.role())
                        .put("question", launch.question())
                        .put("modelId", launch.modelId())
                        .put("modelConfigRevision", launch.modelConfigRevision())
                        .put("deploymentFingerprint", launch.deploymentFingerprint())
                        .put("catalogVersion", launch.catalogVersion())
                        .put("catalogDigest", launch.catalogDigest())
                        .put("asOfDate", launch.asOfDate().toString());
        if (launch.sourceFilters() != null) {
            var f = launch.sourceFilters();
            var node =
                    q.putObject("sourceFilters")
                            .put("period", f.period())
                            .put("asOfDate", f.asOfDate().toString())
                            .put("feeType", f.feeType());
            if (f.minArrearsDays() != null) node.put("minArrearsDays", f.minArrearsDays());
        }
        var r = send(HttpMethod.POST, TURNS, q);
        if (r.status() != 202)
            throw new RemoteFailure(failure(r), r.status() >= 400 && r.status() < 500);
        if (!launch.turnId().toString().equals(r.payload().path("turnId").asText()))
            throw new RemoteFailure("INVALID_PROGRESS", false);
    }

    public Progress poll(UUID turnId) {
        var r = send(HttpMethod.GET, TURNS + "/" + turnId, null);
        if (r.status() == 404) return null;
        if (r.status() != 200) throw new RemoteFailure(failure(r), false);
        try {
            JsonNode p = r.payload();
            if (p == null
                    || !turnId.toString().equals(p.path("turnId").textValue())
                    || !p.path("steps").isArray()
                    || p.path("steps").size() > 6
                    || !p.path("modelCalls").isIntegralNumber()
                    || !p.path("modelCalls").canConvertToInt())
                throw new IllegalArgumentException();
            var status = p.path("status").asText();
            if (!Set.of("RUNNING", "FAILED", "SUCCEEDED").contains(status))
                throw new IllegalArgumentException();
            int calls = p.get("modelCalls").intValue();
            if (calls < 0 || calls > 14) throw new IllegalArgumentException();
            List<Step> steps = new ArrayList<>();
            for (JsonNode item : p.path("steps")) {
                if (!item.path("stepNo").isIntegralNumber()
                        || !item.path("durationMs").isIntegralNumber())
                    throw new IllegalArgumentException();
                var step = json.treeToValue(item, Step.class);
                if (step.stepNo() != steps.size() + 1
                        || step.toolId() == null
                        || !step.toolId().matches("[a-zA-Z0-9_.-]{1,64}")
                        || step.argsDigest() == null
                        || !HASH.matcher(step.argsDigest()).matches()
                        || !Set.of("OK", "TOOL_ERROR", "REJECTED").contains(step.status())
                        || step.durationMs() < 0
                        || !"staff-query-loop-reason-v1".equals(step.promptVersion()))
                    throw new IllegalArgumentException();
                steps.add(step);
            }
            String answer = text(p, "answer", 2000), code = text(p, "failureCode", 80);
            if ("SUCCEEDED".equals(status) && (answer == null || answer.isBlank()))
                throw new IllegalArgumentException();
            if (code != null && !code.matches("[A-Z0-9_]{1,80}"))
                throw new IllegalArgumentException();
            StaffUnpaidQuery.Result result = null;
            if (p.hasNonNull("unpaidResult")) {
                JsonNode u = p.get("unpaidResult");
                List<String> numbers = new ArrayList<>();
                if (!"SUCCEEDED".equals(status)
                        || !u.path("billNos").isArray()
                        || u.get("billNos").size() > 100) throw new IllegalArgumentException();
                for (var number : u.get("billNos")) {
                    if (!number.isTextual() || number.textValue().length() > 128)
                        throw new IllegalArgumentException();
                    numbers.add(number.textValue());
                }
                long bills = count(u, "bills"),
                        unassigned = count(u, "unassignedBills"),
                        people = count(u, "people");
                if (unassigned > bills || people > bills || numbers.size() > bills)
                    throw new IllegalArgumentException();
                String amount = money(u, "amount"), unassignedAmount = money(u, "unassignedAmount");
                result =
                        new StaffUnpaidQuery.Result(
                                people,
                                bills,
                                amount,
                                unassigned,
                                unassignedAmount,
                                List.copyOf(numbers),
                                Instant.parse(u.path("readAt").asText()));
            }
            return new Progress(turnId, status, List.copyOf(steps), calls, answer, code, result);
        } catch (Exception malformed) {
            throw new RemoteFailure("INVALID_PROGRESS", false);
        }
    }

    private static String text(JsonNode p, String key, int max) {
        if (!p.hasNonNull(key)) return null;
        String value = p.get(key).textValue();
        if (value == null || value.codePointCount(0, value.length()) > max)
            throw new IllegalArgumentException();
        return value;
    }

    private static long count(JsonNode n, String key) {
        var value = n.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0)
            throw new IllegalArgumentException();
        return value.longValue();
    }

    private static String money(JsonNode n, String key) {
        String s = text(n, key, 64);
        if (s == null || !s.matches("[0-9]+(?:\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException();
        return s;
    }
}
