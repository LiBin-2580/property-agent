package com.propertyagent.server.agentbridge.queryloop;

import com.fasterxml.jackson.annotation.JsonInclude;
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
            List<String> roles,
            String lastToolId,
            String question,
            String modelId,
            long modelConfigRevision,
            String deploymentFingerprint,
            String catalogVersion,
            String catalogDigest,
            FinanceChatService.Filters sourceFilters,
            LocalDate asOfDate,
            boolean clarifyEnabled,
            boolean conversationMode,
            ConversationContext conversationContext,
            boolean nativeTools,
            HistoryOptions historyOptions) {
        public Launch(UUID turnId, UUID tenantId, UUID communityId, UUID actorId, String role,
                String question, String modelId, long revision, String fingerprint, String catalogVersion,
                String catalogDigest, FinanceChatService.Filters source, LocalDate asOf, boolean clarifyEnabled,
                boolean conversationMode, ConversationContext context, boolean nativeTools) {
            this(turnId, tenantId, communityId, actorId, role, List.of(role), null, question, modelId, revision, fingerprint,
                    catalogVersion, catalogDigest, source, asOf, clarifyEnabled, conversationMode, context,
                    nativeTools, null);
        }
        public Launch(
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
            this(
                    turnId,
                    tenantId,
                    communityId,
                    actorId,
                    role,
                    List.of(role),
                    null,
                    question,
                    modelId,
                    modelConfigRevision,
                    deploymentFingerprint,
                    catalogVersion,
                    catalogDigest,
                    sourceFilters,
                    asOfDate,
                    false,
                    false,
                    null,
                    false,
                    null);
        }

        public Launch(UUID turnId, UUID tenantId, UUID communityId, UUID actorId, String role,
                String question, String modelId, long revision, String fingerprint, String catalogVersion,
                String catalogDigest, FinanceChatService.Filters source, LocalDate asOf, boolean clarifyEnabled,
                ConversationContext context) {
            this(turnId, tenantId, communityId, actorId, role, List.of(role), null, question, modelId, revision, fingerprint,
                    catalogVersion, catalogDigest, source, asOf, clarifyEnabled, clarifyEnabled, context, false, null);
        }

        public Launch(UUID turnId, UUID tenantId, UUID communityId, UUID actorId, String role,
                String question, String modelId, long revision, String fingerprint, String catalogVersion,
                String catalogDigest, FinanceChatService.Filters source, LocalDate asOf, boolean clarifyEnabled,
                boolean conversationMode, ConversationContext context) {
            this(turnId, tenantId, communityId, actorId, role, List.of(role), null, question, modelId, revision, fingerprint,
                    catalogVersion, catalogDigest, source, asOf, clarifyEnabled, conversationMode, context, false, null);
        }

        public Launch pinned(String fingerprint) {
            return new Launch(
                    turnId,
                    tenantId,
                    communityId,
                    actorId,
                    role,
                    roles,
                    lastToolId,
                    question,
                    modelId,
                    modelConfigRevision,
                    fingerprint,
                    catalogVersion,
                    catalogDigest,
                    sourceFilters,
                    asOfDate,
                    clarifyEnabled,
                    conversationMode,
                    conversationContext,
                    nativeTools,
                    historyOptions);
        }

        public Launch withHistoryOptions(HistoryOptions options) {
            return new Launch(turnId, tenantId, communityId, actorId, role, roles, lastToolId, question, modelId,
                    modelConfigRevision, deploymentFingerprint, catalogVersion, catalogDigest, sourceFilters,
                    asOfDate, clarifyEnabled, conversationMode, conversationContext, nativeTools, options);
        }
    }

    public record TraceHint(String toolId, String status) {}

    public record HistoryOptions(
            boolean summaryEnabled, List<Integer> summarySourceIndexes, Long summaryModelConfigRevision,
            String summaryDeploymentFingerprint, List<TraceHint> toolTraceHints) {
        public boolean generatesSummary() {
            return summaryEnabled && summarySourceIndexes.isEmpty();
        }
    }

    // Only explicitly selected source conditions enter the demo prompt.
    public record ConversationContext(List<Projection> recentTurns, Integer sourceIndex) {
        public ConversationContext(List<Projection> recentTurns) { this(recentTurns, null); }

        public JsonNode json() {
            var body = Projection.JSON.createObjectNode();
            var turns = body.putArray("recentTurns");
            for (var source : recentTurns) turns.add(source.json());
            if (sourceIndex != null) body.put("sourceIndex", sourceIndex);
            return body;
        }

        public String digest() {
            try {
                return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(json().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException("SHA-256 unavailable", impossible);
            }
        }
    }

    public record Projection(
            String period,
            String feeType,
            LocalDate asOfDate,
            Integer minArrearsDays,
            List<String> billNos) {
        private static final JsonMapper JSON = new JsonMapper();

        public Projection {
            if (!"PROPERTY_FEE".equals(feeType)
                    || period == null
                    || !period.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])")
                    || asOfDate == null
                    || minArrearsDays != null && (minArrearsDays < 1 || minArrearsDays > 3650))
                throw new IllegalArgumentException("Invalid unpaid history conditions");
            if (billNos != null) {
                if (billNos.isEmpty()
                        || billNos.size() > 20
                        || billNos.stream().distinct().count() != billNos.size()
                        || billNos.stream().anyMatch(n -> n == null || !n.matches("[A-Z][0-9]{2}")))
                    throw new IllegalArgumentException("Invalid demo bill selection");
                billNos = List.copyOf(billNos);
            }
        }

        public FinanceChatService.Filters filters() {
            return new FinanceChatService.Filters(period, feeType, asOfDate, minArrearsDays);
        }

        public Projection filtersOnly() {
            return new Projection(period, feeType, asOfDate, minArrearsDays, null);
        }

        public JsonNode json() {
            var node =
                    JSON.createObjectNode()
                            .put("period", period)
                            .put("feeType", feeType)
                            .put("asOfDate", asOfDate.toString());
            if (minArrearsDays != null) node.put("minArrearsDays", minArrearsDays);
            if (billNos != null) {
                var list = node.putArray("billNos");
                billNos.forEach(list::add);
            }
            return node;
        }

        /** Decode only canonical, complete fields authenticated by the original business read. */
        public static Projection stored(String raw, FinanceChatService.Filters effective) {
            if (raw == null || raw.length() > 2000 || effective == null) return null;
            try {
                var doc = JSON.readTree(raw);
                if (!doc.isObject()) return null;
                List<String> numbers = null;
                if (doc.has("billNos")) {
                    if (!doc.get("billNos").isArray() || doc.get("billNos").size() > 20)
                        return null;
                    numbers = new ArrayList<>();
                    for (var n : doc.get("billNos")) numbers.add(n.textValue());
                }
                var projected =
                        new Projection(
                                doc.path("period").textValue(),
                                doc.path("feeType").textValue(),
                                LocalDate.parse(doc.path("asOfDate").asText("")),
                                doc.has("minArrearsDays")
                                        ? doc.get("minArrearsDays").intValue()
                                        : null,
                                numbers);
                return projected.filters().equals(effective) && projected.json().equals(doc)
                        ? projected
                        : null;
            } catch (java.io.IOException
                    | IllegalArgumentException
                    | java.time.DateTimeException invalid) {
                return null;
            }
        }
    }

    public record Clarification(
            String field, String question, List<String> options, boolean allowFreeText) {
        public static final String PERIOD_QUESTION = "要查哪个月的未缴物业费？";
        public static final String OVERDUE_QUESTION = "要查至少逾期多少天的未缴物业费？";

        public static Clarification period(List<String> options) {
            return new Clarification("period", PERIOD_QUESTION, List.copyOf(options), true);
        }

        public static Clarification overdue(List<String> options) {
            return new Clarification("minArrearsDays", OVERDUE_QUESTION, List.copyOf(options), true);
        }

        public static boolean validOverdueOption(String value) {
            return value.matches("[1-9][0-9]{0,3}") && Integer.parseInt(value) <= 3650;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Step(
            int stepNo,
            String toolId,
            String argsDigest,
            String status,
            int durationMs,
            String promptVersion,
            Integer startedOffsetMs) {
        public Step(int stepNo, String toolId, String argsDigest, String status, int durationMs, String promptVersion) {
            this(stepNo, toolId, argsDigest, status, durationMs, promptVersion, null);
        }
    }

    public record ActiveTool(int stepNo, String toolId) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ModelCall(
            int callNo,
            Integer stepNo,
            String modelId,
            String promptVersion,
            Integer inputTokens,
            Integer outputTokens,
            int latencyMs,
            String finishReason,
            String decisionKind,
            boolean invalidOutput,
            Integer startedOffsetMs,
            String purpose,
            Long estimatedCostMicrosCny) {
        public ModelCall(int callNo, Integer stepNo, String modelId, String promptVersion,
                Integer inputTokens, Integer outputTokens, int latencyMs, String finishReason,
                String decisionKind, boolean invalidOutput, Integer startedOffsetMs, String purpose) {
            this(callNo, stepNo, modelId, promptVersion, inputTokens, outputTokens, latencyMs, finishReason,
                    decisionKind, invalidOutput, startedOffsetMs, purpose, null);
        }
        public ModelCall(int callNo, Integer stepNo, String modelId, String promptVersion,
                Integer inputTokens, Integer outputTokens, int latencyMs, String finishReason,
                String decisionKind, boolean invalidOutput) {
            this(callNo, stepNo, modelId, promptVersion, inputTokens, outputTokens, latencyMs, finishReason,
                    decisionKind, invalidOutput, null, null);
        }
    }

    public record Progress(
            UUID turnId,
            String status,
            List<Step> steps,
            int modelCalls,
            String answer,
            String failureCode,
            StaffUnpaidQuery.Result unpaidResult,
            Clarification clarification,
            List<ModelCall> modelCallRecords,
            ActiveTool activeTool,
            boolean verifiedProgress,
            List<Integer> summarySourceIndexes) {
        public Progress(UUID turnId, String status, List<Step> steps, int modelCalls, String answer,
                String failureCode, StaffUnpaidQuery.Result unpaidResult, Clarification clarification,
                List<ModelCall> modelCallRecords, ActiveTool activeTool, boolean verifiedProgress) {
            this(turnId, status, steps, modelCalls, answer, failureCode, unpaidResult, clarification,
                    modelCallRecords, activeTool, verifiedProgress, List.of());
        }
        public Progress(UUID turnId, String status, List<Step> steps, int modelCalls, String answer,
                String failureCode, StaffUnpaidQuery.Result unpaidResult, Clarification clarification,
                List<ModelCall> modelCallRecords, ActiveTool activeTool) {
            this(turnId, status, steps, modelCalls, answer, failureCode, unpaidResult, clarification,
                    modelCallRecords, activeTool, false);
        }

        public Progress(UUID turnId, String status, List<Step> steps, int modelCalls, String answer,
                String failureCode, StaffUnpaidQuery.Result unpaidResult, Clarification clarification,
                List<ModelCall> modelCallRecords) {
            this(turnId, status, steps, modelCalls, answer, failureCode, unpaidResult, clarification,
                    modelCallRecords, null);
        }
        public Progress(
                UUID turnId,
                String status,
                List<Step> steps,
                int modelCalls,
                String answer,
                String failureCode,
                StaffUnpaidQuery.Result unpaidResult,
                Clarification clarification) {
            this(turnId, status, steps, modelCalls, answer, failureCode, unpaidResult, clarification,
                    List.of());
        }

        public Progress(
                UUID turnId,
                String status,
                List<Step> steps,
                int modelCalls,
                String answer,
                String failureCode,
                StaffUnpaidQuery.Result unpaidResult) {
            this(turnId, status, steps, modelCalls, answer, failureCode, unpaidResult, null);
        }
    }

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

    private record Response(int status, JsonNode payload, boolean verifiedProgress) {}

    private Response send(HttpMethod method, String path, JsonNode data) {
        try {
            byte[] body = data == null ? new byte[0] : json.writeValueAsBytes(data);
            var requestSignature = signer.sign(method.name(), path, body);
            var req =
                    client.method(method)
                            .uri(path)
                            .headers(h -> h.setAll(requestSignature));
            if (data != null) req.contentType(MediaType.APPLICATION_JSON).body(body);
            return req.exchange(
                    (sent, received) -> {
                        byte[] bytes = received.getBody().readNBytes(131073);
                        if (bytes.length > 131072)
                            throw new RemoteFailure("INVALID_PROGRESS", false);
                        var proof = received.getHeaders().get("X-P017-Progress-Signature");
                        boolean verified = HttpMethod.GET.equals(method) && path.startsWith(TURNS + "/")
                                && proof != null && proof.size() == 1
                                && signer.verifyResponse(path, bytes, requestSignature, proof.get(0));
                        return new Response(
                                received.getStatusCode().value(),
                                bytes.length == 0 ? json.createObjectNode() : json.readTree(bytes),
                                verified);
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
        return profile(model, false);
    }

    public String profile(String model, boolean nativeTools) {
        var q = json.createObjectNode().put("modelId", model).put("purpose", "QUERY_LOOP");
        if (nativeTools) q.put("nativeTools", true);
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
                        .put("modelCallAuditEnabled", true)
                        .put("asOfDate", launch.asOfDate().toString());
        var rolesNode = q.putArray("roles");
        launch.roles().forEach(rolesNode::add);
        if (launch.lastToolId() != null) q.put("lastToolId", launch.lastToolId());
        if (launch.sourceFilters() != null) {
            var f = launch.sourceFilters();
            var node =
                    q.putObject("sourceFilters")
                            .put("period", f.period())
                            .put("asOfDate", f.asOfDate().toString())
                            .put("feeType", f.feeType());
            if (f.minArrearsDays() != null) node.put("minArrearsDays", f.minArrearsDays());
        }
        if (launch.clarifyEnabled()) q.put("clarifyEnabled", true);
        if (launch.nativeTools()) q.put("nativeTools", true);
        var options = launch.historyOptions();
        if (options != null) {
            if (options.summaryEnabled()) {
                q.put("summaryEnabled", true);
                if (!options.summarySourceIndexes().isEmpty()) {
                    var indexes = q.putArray("summarySourceIndexes");
                    options.summarySourceIndexes().forEach(indexes::add);
                }
                if (options.summaryModelConfigRevision() != null) {
                    q.put("summaryModelConfigRevision", options.summaryModelConfigRevision());
                    q.put("summaryDeploymentFingerprint", options.summaryDeploymentFingerprint());
                }
            }
            if (!options.toolTraceHints().isEmpty()) {
                var hints = q.putArray("toolTraceHints");
                for (var hint : options.toolTraceHints())
                    hints.addObject().put("toolId", hint.toolId()).put("status", hint.status());
            }
        }
        if (launch.conversationMode()) q.put("conversationMode", true);
        if (launch.conversationContext() != null) {
            var history = launch.conversationContext().json();
            if (history.toString().length() > 2000)
                throw new RemoteFailure("INVALID_CONTEXT", true);
            q.set("conversationContext", history);
        }
        var r = send(HttpMethod.POST, TURNS, q);
        if (r.status() != 202)
            throw new RemoteFailure(failure(r), r.status() >= 400 && r.status() < 500);
        if (!launch.turnId().toString().equals(r.payload().path("turnId").asText()))
            throw new RemoteFailure("INVALID_PROGRESS", false);
    }

    public void stop(UUID turnId) {
        var response = send(HttpMethod.POST, TURNS + "/" + turnId + "/stop", null);
        if (response.status() != 200 && response.status() != 204 && response.status() != 404)
            throw new RemoteFailure(failure(response), false);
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
            if (!Set.of("RUNNING", "FAILED", "SUCCEEDED", "CLARIFY", "CANCELLED").contains(status))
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
                        || (step.startedOffsetMs() != null
                                && (step.startedOffsetMs() < 0 || step.startedOffsetMs() > 120000))
                        || !Set.of("staff-query-loop-reason-v1", "staff-query-loop-reason-v2")
                                .contains(step.promptVersion()))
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
            Clarification clarification = null;
            if ("CLARIFY".equals(status)) {
                var card = p.path("clarification");
                if (!steps.isEmpty()
                        || answer != null
                        || result != null
                        || code != null
                        || !card.isObject()
                        || card.size() != 4
                        || !card.path("allowFreeText").isBoolean()
                        || !card.path("allowFreeText").booleanValue()
                        || !card.path("options").isArray()
                        || card.path("options").size() > 10) throw new IllegalArgumentException();
                String field = card.path("field").textValue();
                boolean period = "period".equals(field);
                if ((!period && !"minArrearsDays".equals(field))
                        || !(period ? Clarification.PERIOD_QUESTION : Clarification.OVERDUE_QUESTION)
                                .equals(card.path("question").textValue()))
                    throw new IllegalArgumentException();
                List<String> options = new ArrayList<>();
                for (var option : card.get("options")) {
                    if (!option.isTextual()
                            || !(period
                                    ? option.textValue().matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])")
                                    : Clarification.validOverdueOption(option.textValue()))
                            || options.contains(option.textValue()))
                        throw new IllegalArgumentException();
                    options.add(option.textValue());
                }
                clarification = period ? Clarification.period(options) : Clarification.overdue(options);
            } else if (p.hasNonNull("clarification")) throw new IllegalArgumentException();
            ActiveTool active = null;
            if (p.hasNonNull("activeTool")) {
                var tool = p.get("activeTool");
                String toolId = text(tool, "toolId", 64);
                int stepNo = auditInt(tool, "stepNo");
                if (!"RUNNING".equals(status) || !tool.isObject() || tool.size() != 2
                        || stepNo != steps.size() + 1 || stepNo > 6
                        || toolId == null || !toolId.matches("[A-Za-z0-9_.-]+"))
                    throw new IllegalArgumentException();
                active = new ActiveTool(stepNo, toolId);
            }
            if ("CANCELLED".equals(status) && (answer != null || code != null || result != null))
                throw new IllegalArgumentException();
            var audit = r.verifiedProgress() ? modelCalls(p.path("modelCallRecords"), calls) : List.<ModelCall>of();
            return new Progress(
                    turnId, status, List.copyOf(steps), calls, answer, code, result, clarification,
                    audit, active, r.verifiedProgress(),
                    r.verifiedProgress() ? summaryIndexes(p.path("summarySourceIndexes")) : List.of());
        } catch (Exception malformed) {
            throw new RemoteFailure("INVALID_PROGRESS", false);
        }
    }

    private static List<Integer> summaryIndexes(JsonNode node) {
        if (!node.isArray() || node.size() > 3) return List.of();
        var indexes = new ArrayList<Integer>(3);
        for (var index : node) {
            if (!index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() < 0
                    || index.intValue() > 2 || indexes.contains(index.intValue())) return List.of();
            indexes.add(index.intValue());
        }
        return List.copyOf(indexes);
    }

    private static List<ModelCall> modelCalls(JsonNode records, int calls) {
        if (!records.isArray() || records.size() > calls) return List.of();
        var parsed = new ArrayList<ModelCall>();
        int last = 0;
        try {
            for (var r : records) {
                if (!r.isObject() || !r.path("invalidOutput").isBoolean())
                    throw new IllegalArgumentException();
                var fields = Set.of("callNo", "stepNo", "modelId", "promptVersion", "inputTokens",
                        "outputTokens", "latencyMs", "finishReason", "decisionKind", "invalidOutput",
                        "startedOffsetMs", "purpose", "estimatedCostMicrosCny");
                for (var names = r.fieldNames(); names.hasNext(); ) {
                    if (!fields.contains(names.next())) throw new IllegalArgumentException();
                }
                int callNo = auditInt(r, "callNo");
                Integer step = r.hasNonNull("stepNo") ? auditInt(r, "stepNo") : null;
                String model = text(r, "modelId", 80);
                String prompt = text(r, "promptVersion", 80);
                String finish = text(r, "finishReason", 32);
                String kind = text(r, "decisionKind", 7);
                String purpose = text(r, "purpose", 7);
                boolean summary = "SUMMARY".equals(purpose);
                Integer started = r.hasNonNull("startedOffsetMs") ? auditInt(r, "startedOffsetMs") : null;
                Long estimated = r.hasNonNull("estimatedCostMicrosCny") ? count(r, "estimatedCostMicrosCny") : null;
                if (callNo <= last || callNo > calls || (step != null && (step < 1 || step > 6))
                        || model == null || !model.matches("[A-Za-z0-9][A-Za-z0-9_.-]*")
                        || prompt == null || (!summary && !Set.of("staff-query-loop-reason-v1",
                                "staff-query-loop-reason-v2").contains(prompt))
                        || (purpose != null && !summary)
                        || (summary && (!"staff-query-loop-summary-v1".equals(prompt)
                                || !"deepseek-flash".equals(model) || step != null || kind != null))
                        || (started != null && started > 120000)
                        || (estimated != null && (estimated > 10_000_000_000L
                                || !r.hasNonNull("inputTokens") || !r.hasNonNull("outputTokens")))
                        || (finish != null && !Set.of("stop", "tool_calls", "length", "content_filter", "error").contains(finish))
                        || (kind != null && !Set.of("TOOL", "FINAL", "CLARIFY").contains(kind)))
                    throw new IllegalArgumentException();
                parsed.add(new ModelCall(callNo, step, model, prompt,
                        r.hasNonNull("inputTokens") ? auditInt(r, "inputTokens") : null,
                        r.hasNonNull("outputTokens") ? auditInt(r, "outputTokens") : null,
                        auditInt(r, "latencyMs"), finish, kind, r.get("invalidOutput").booleanValue(),
                        started, purpose, estimated));
                last = callNo;
            }
            return List.copyOf(parsed);
        } catch (IllegalArgumentException malformedAudit) {
            return List.of();
        }
    }

    private static int auditInt(JsonNode node, String key) {
        var value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0)
            throw new IllegalArgumentException();
        return value.intValue();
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
