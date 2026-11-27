package com.propertyagent.server.agentbridge.queryloop;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.shared.BusinessException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Component
public class StaffToolCatalog {
    private static final Logger LOG = LoggerFactory.getLogger(StaffToolCatalog.class);
    public static final String UNPAID = "fin.bills.unpaid_query";
    public static final String RECEIPTS = "fin.bills.collection_summary";
    public static final String BILLS = "fin.bills.query";
    public static final String ARREARS = "fin.arrears.query";
    public static final String CHARGE_STANDARD = "fin.charge_standard.query";
    public static final String TASKS = "fin.collection.tasks";
    public static final String AUDIT = "ops.audit.query";
    public static final String APPROVAL = "ops.approval.query";
    public static final String AUDIT_EXCEPTION = "ops.audit_exception.query";
    public static final String DASHBOARD = "ops.dashboard.overview";
    public static final String KNOWLEDGE = "kb.article.search";
    public static final String WORK_ORDER = "wo.work_order.overview";
    public static final String CONVERSATION = "cs.conversation.overview";
    private static final Set<String> KNOWN =
            Set.of(
                    UNPAID,
                    RECEIPTS,
                    BILLS,
                    ARREARS,
                    CHARGE_STANDARD,
                    TASKS,
                    AUDIT,
                    APPROVAL,
                    AUDIT_EXCEPTION,
                    DASHBOARD,
                    KNOWLEDGE,
                    WORK_ORDER,
                    CONVERSATION);
    private static final String RESOURCE = "staff_tool_catalog.json";
    public static final String VERSION = "staff-query-tools-v7";
    private static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();

    private record Entry(Set<String> roles, JsonNode schema) {}

    private final Map<String, Entry> tools;
    private final int maxSteps;
    private final String digest;

    private record Document(JsonNode root, String digest) {}

    public StaffToolCatalog(@Value("${P017_STAFF_TOOL_CATALOG_PATH:}") String file) {
        Map<String, Entry> loaded = Map.of();
        int maximum = 0;
        String loadedDigest = "";
        try (var packaged = new ClassPathResource(RESOURCE).getInputStream()) {
            Document original = read(packaged), selected = original;
            if (!file.isBlank()) {
                try (var override = Files.newInputStream(Path.of(file))) {
                    selected = read(override);
                }
            }
            JsonNode trusted = original.root(), doc = selected.root();
            if (!fields(doc).equals(Set.of("version", "maxToolSteps", "tools"))
                    || !VERSION.equals(doc.path("version").textValue())
                    || !integer(doc.path("maxToolSteps"), 1, 6)
                    || !doc.path("tools").isArray()) throw new IOException();
            Map<String, JsonNode> knownShapes = new HashMap<>();
            trusted.path("tools")
                    .forEach(t -> knownShapes.put(t.path("toolId").asText(), t.path("parameters")));
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (JsonNode t : doc.path("tools")) {
                String id = t.path("toolId").textValue();
                if (!fields(t).equals(Set.of("toolId", "description", "roles", "parameters"))
                        || id == null
                        || !KNOWN.contains(id)
                        || !t.path("description").isTextual()
                        || t.path("description").asText().isBlank()
                        || !t.path("roles").isArray()
                        || !t.path("parameters").equals(knownShapes.get(id))
                        || !closedSchema(id, t.path("parameters"))) throw new IOException();
                Set<String> roles = new HashSet<>();
                for (var role : t.path("roles")) {
                    if (!role.isTextual()
                            || !Set.of("ROLE-001", "ROLE-002", "ROLE-003").contains(role.asText())
                            || !roles.add(role.asText())) throw new IOException();
                }
                if (roles.isEmpty()
                        || entries.putIfAbsent(
                                        id, new Entry(Set.copyOf(roles), t.get("parameters")))
                                != null) throw new IOException();
            }
            if (!entries.keySet().equals(KNOWN)) throw new IOException();
            loaded = Collections.unmodifiableMap(entries);
            maximum = doc.get("maxToolSteps").intValue();
            loadedDigest = selected.digest();
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("staff_query_catalog_unavailable");
        }
        tools = loaded;
        maxSteps = maximum;
        digest = loadedDigest;
    }

    private static Document read(InputStream in) throws IOException {
        byte[] data = in.readNBytes(32769);
        if (data.length > 32768) throw new IOException();
        String raw = new String(data, StandardCharsets.UTF_8);
        if (raw.startsWith("\uFEFF")) raw = raw.substring(1);
        raw = raw.replace("\r\n", "\n");
        var doc = JSON.readTree(raw);
        if (doc == null || !doc.isObject()) throw new IOException();
        try {
            return new Document(
                    doc,
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(raw.getBytes(StandardCharsets.UTF_8))));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String INSTANT_PATTERN =
            "^[0-9]{4}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]([.][0-9]{1,9})?(Z|[+-]([01][0-9]|2[0-3]):[0-5][0-9])$";
    private static final String DATE_PATTERN = "^[0-9]{4}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$";
    private static final Set<String> FEE_TYPES = Set.of("PROPERTY_FEE", "PARKING_FEE");
    private static final Set<String> BILL_STATUSES =
            Set.of("CONFIRMED_UNPAID", "PARTIALLY_PAID", "PAID", "CANCELLED");
    private static final Set<String> STANDARD_STATUSES = Set.of("ACTIVE", "DISABLED");
    private static final Set<String> AUDIT_DOMAINS =
            Set.of(
                    "IDENTITY",
                    "PROPERTY",
                    "CUSTOMER_SERVICE",
                    "WORK_ORDER",
                    "BILLING",
                    "COLLECTION",
                    "APPROVAL",
                    "AGENT",
                    "OPERATIONS");
    private static final Set<String> APPROVAL_STATUSES =
            Set.of(
                    "PENDING",
                    "APPROVED",
                    "REJECTED",
                    "RETURNED",
                    "WITHDRAWN",
                    "EXPIRED",
                    "INVALIDATED");
    private static final Set<String> AUDIT_EXCEPTION_STATUSES =
            Set.of("OPEN", "IN_PROGRESS", "CLOSED");
    private static final Set<String> AUDIT_EXCEPTION_ASSIGNMENTS =
            Set.of("all", "mine", "unassigned");
    private static final Set<String> WORK_ORDER_STATUSES =
            Set.of(
                    "PENDING_INFO",
                    "PENDING_ASSIGNMENT",
                    "PENDING_ACCEPTANCE",
                    "IN_PROGRESS",
                    "PENDING_INSPECTION",
                    "CLOSED",
                    "CANCELLED",
                    "REJECTED");
    private static final Set<String> WORK_ORDER_RISKS =
            Set.of("NORMAL", "EMERGENCY", "L3_RISK");
    private static final Set<String> CONVERSATION_STATUSES =
            Set.of("OPEN", "WAITING_OWNER", "WAITING_STAFF", "RESOLVED");
    private static final Set<String> CONVERSATION_CONTROL_STATES =
            Set.of("AGENT_ACTIVE", "HUMAN_TAKEOVER", "PAUSED");
    private static final Set<String> KNOWLEDGE_PAGE_TYPES =
            Set.of("FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY");

    private static boolean closedSchema(String id, JsonNode schema) {
        var allowed =
                switch (id) {
                    case UNPAID -> Set.of("period", "minArrearsDays");
                    case RECEIPTS -> Set.of("period");
                    case BILLS -> Set.of("feeType", "status", "periodStart", "periodEnd");
                    case ARREARS -> Set.of("feeType");
                    case CHARGE_STANDARD -> Set.of("feeType", "status", "includeHistory");
                    case TASKS -> Set.of("billNos", "status");
                    case AUDIT -> Set.of("from", "to", "businessDomain", "result");
                    case APPROVAL -> Set.of("view", "status", "createdFrom", "createdTo");
                    case AUDIT_EXCEPTION -> Set.of("status", "assignment");
                    case DASHBOARD -> Set.of("includeActivity");
                    case KNOWLEDGE -> Set.of("keyword", "limit", "pageType");
                    case WORK_ORDER -> Set.of("status", "riskLevel");
                    case CONVERSATION -> Set.of("statDate", "status", "controlState");
                    default -> Set.<String>of();
                };
        if (!"object".equals(schema.path("type").textValue())
                || !schema.path("additionalProperties").isBoolean()
                || schema.get("additionalProperties").booleanValue()
                || !fields(schema.path("properties")).equals(allowed)
                || !schema.path("required").isArray()) return false;
        Set<String> required = new HashSet<>();
        for (var key : schema.get("required"))
            if (!key.isTextual() || !allowed.contains(key.asText()) || !required.add(key.asText()))
                return false;
        Set<String> expectedRequired =
                switch (id) {
                    case RECEIPTS -> Set.of("period");
                    case KNOWLEDGE -> Set.of("keyword");
                    default -> Set.of();
                };
        if (!required.equals(expectedRequired)) return false;
        var props = schema.get("properties");
        if (props.has("period")
                && (!"string".equals(props.path("period").path("type").textValue())
                        || !"^[1-9][0-9]{3}-(0[1-9]|1[0-2])$"
                                .equals(props.path("period").path("pattern").textValue())))
            return false;
        if (props.has("minArrearsDays")) {
            var days = props.get("minArrearsDays");
            if (!"integer".equals(days.path("type").textValue())
                    || !integer(days.path("minimum"), 0, 0)
                    || !integer(days.path("maximum"), 1, 3650)) return false;
        }
        if (props.has("billNos")) {
            var list = props.get("billNos");
            var item = list.path("items");
            var status = props.path("status");
            if (!"array".equals(list.path("type").textValue())
                    || !integer(list.path("minItems"), 1, 1)
                    || !integer(list.path("maxItems"), 1, 20)
                    || !list.path("uniqueItems").isBoolean()
                    || !list.path("uniqueItems").booleanValue()
                    || !"string".equals(item.path("type").textValue())
                    || !integer(item.path("minLength"), 1, 1)
                    || !integer(item.path("maxLength"), 1, 32)
                    || !"string".equals(status.path("type").textValue())
                    || !status.path("enum").isArray()
                    || status.get("enum").isEmpty()) return false;
            for (var value : status.get("enum"))
                if (!value.isTextual()
                        || !Set.of("ACTIVE", "PAUSED", "COMPLETED", "CANCELLED")
                                .contains(value.asText())) return false;
        }
        if (id.equals(AUDIT)) {
            for (String field : new String[] {"from", "to"})
                if (!stringPattern(props, field, INSTANT_PATTERN, Set.of("type", "pattern")))
                    return false;
            if (!stringEnum(props, "businessDomain", AUDIT_DOMAINS, Set.of("type", "enum")))
                return false;
            if (!stringEnum(props, "result", Set.of("SUCCESS", "FAILURE"), Set.of("type", "enum")))
                return false;
        }
        if (id.equals(APPROVAL)) {
            if (!stringEnum(props, "view", Set.of("pending", "mine"), Set.of("type", "enum")))
                return false;
            if (!stringEnum(props, "status", APPROVAL_STATUSES, Set.of("type", "enum")))
                return false;
            for (String field : new String[] {"createdFrom", "createdTo"})
                if (!stringPattern(props, field, DATE_PATTERN, Set.of("type", "pattern")))
                    return false;
        }
        if (id.equals(AUDIT_EXCEPTION)) {
            if (!stringEnum(
                    props, "status", AUDIT_EXCEPTION_STATUSES, Set.of("type", "enum")))
                return false;
            if (!stringEnum(
                    props, "assignment", AUDIT_EXCEPTION_ASSIGNMENTS, Set.of("type", "enum")))
                return false;
        }
        if (id.equals(WORK_ORDER)) {
            if (!stringEnum(props, "status", WORK_ORDER_STATUSES, Set.of("type", "enum")))
                return false;
            if (!stringEnum(props, "riskLevel", WORK_ORDER_RISKS, Set.of("type", "enum")))
                return false;
        }
        if (id.equals(CONVERSATION)) {
            if (!stringPattern(props, "statDate", DATE_PATTERN, Set.of("type", "pattern")))
                return false;
            if (!stringEnum(props, "status", CONVERSATION_STATUSES, Set.of("type", "enum")))
                return false;
            if (!stringEnum(
                    props, "controlState", CONVERSATION_CONTROL_STATES, Set.of("type", "enum")))
                return false;
        }
        if (id.equals(BILLS)) {
            if (!stringEnum(props, "feeType", FEE_TYPES, Set.of("type", "enum"))) return false;
            if (!stringEnum(props, "status", BILL_STATUSES, Set.of("type", "enum"))) return false;
            for (String field : new String[] {"periodStart", "periodEnd"})
                if (!stringPattern(props, field, DATE_PATTERN, Set.of("type", "pattern")))
                    return false;
        }
        if (id.equals(ARREARS)) {
            if (!stringEnum(props, "feeType", FEE_TYPES, Set.of("type", "enum"))) return false;
        }
        if (id.equals(CHARGE_STANDARD)) {
            if (!stringEnum(props, "feeType", FEE_TYPES, Set.of("type", "enum"))) return false;
            if (!stringEnum(props, "status", STANDARD_STATUSES, Set.of("type", "enum")))
                return false;
            if (!booleanField(props, "includeHistory")) return false;
        }
        if (id.equals(DASHBOARD)) {
            if (!booleanField(props, "includeActivity")) return false;
        }
        if (id.equals(KNOWLEDGE)) {
            if (!stringLength(props, "keyword", 1, 50)) return false;
            if (!integerRange(props, "limit", 1, 10)) return false;
            if (!stringEnum(props, "pageType", KNOWLEDGE_PAGE_TYPES, Set.of("type", "enum")))
                return false;
        }
        return true;
    }

    private static boolean booleanField(JsonNode props, String field) {
        var node = props.get(field);
        return node != null
                && node.isObject()
                && fields(node).equals(Set.of("type"))
                && "boolean".equals(node.path("type").textValue());
    }

    private static boolean stringLength(JsonNode props, String field, int min, int max) {
        var node = props.get(field);
        return node != null
                && node.isObject()
                && fields(node).equals(Set.of("type", "minLength", "maxLength"))
                && "string".equals(node.path("type").textValue())
                && integer(node.get("minLength"), min, min)
                && integer(node.get("maxLength"), max, max);
    }

    private static boolean integerRange(JsonNode props, String field, int min, int max) {
        var node = props.get(field);
        return node != null
                && node.isObject()
                && fields(node).equals(Set.of("type", "minimum", "maximum"))
                && "integer".equals(node.path("type").textValue())
                && integer(node.get("minimum"), min, min)
                && integer(node.get("maximum"), max, max);
    }

    private static boolean stringPattern(
            JsonNode props, String field, String pattern, Set<String> shape) {
        var node = props.get(field);
        if (node == null
                || !node.isObject()
                || !fields(node).equals(shape)
                || !"string".equals(node.path("type").textValue())
                || !pattern.equals(node.path("pattern").textValue())) return false;
        return true;
    }

    private static boolean stringEnum(
            JsonNode props, String field, Set<String> values, Set<String> shape) {
        var node = props.get(field);
        if (node == null
                || !node.isObject()
                || !fields(node).equals(shape)
                || !"string".equals(node.path("type").textValue())
                || !node.path("enum").isArray()) return false;
        Set<String> seen = new HashSet<>();
        for (var value : node.get("enum")) {
            if (!value.isTextual() || !values.contains(value.asText()) || !seen.add(value.asText()))
                return false;
        }
        return seen.equals(values);
    }

    private static Set<String> fields(JsonNode n) {
        Set<String> set = new HashSet<>();
        n.fieldNames().forEachRemaining(set::add);
        return set;
    }

    public boolean available() {
        return !tools.isEmpty();
    }

    public String version() {
        return VERSION;
    }

    /** T10 catalog (13 tools, kb.article.search ROLE-001 only); kept for historical turns. */
    public static final String V6_DIGEST =
            "54e6ca909a8e6994780a795f0741337744bc3676d6063180e449e7e31c69364c";
    /** T09-only intermediate catalog (11 tools); kept for builds that ran before T10 landed. */
    public static final String V5_DIGEST =
            "de3aa95d47a1baf725a1c010d309b7a0e09d82c70f0f7f4fcde2e784719ffa14";
    public static final String V4_DIGEST =
            "f294004e6c55efd115c1dddab22f3d7e269f2de9094b750225660dbf2d109096";
    public static final String V3_DIGEST =
            "dc849bc04f891700ce8e9d05715e609cdc3b1f286a1617358d40a8c21cd01525";
    public static final String V2_DIGEST =
            "fc40d6174e9ab7ca31595006c44cf3bcfa2c7477e06639b352c0bdf86a9357ad";
    public static final String V1_DIGEST =
            "2e9a862fa7521a06c9e1fb102c3513c68f6e8bb8966da5a59a2dc79f89961d59";
    private static final List<String> KNOWN_DIGESTS =
            List.of(V6_DIGEST, V5_DIGEST, V4_DIGEST, V3_DIGEST, V2_DIGEST, V1_DIGEST);

    public String digest() {
        return digest;
    }

    public List<String> readableDigests() {
        if (digest == null || digest.isBlank()) {
            return KNOWN_DIGESTS;
        }
        if (V1_DIGEST.equals(digest)) return List.of(V1_DIGEST);
        if (V2_DIGEST.equals(digest)) return List.of(V2_DIGEST, V1_DIGEST);
        if (V3_DIGEST.equals(digest)) return List.of(V3_DIGEST, V2_DIGEST, V1_DIGEST);
        if (V4_DIGEST.equals(digest))
            return List.of(V4_DIGEST, V3_DIGEST, V2_DIGEST, V1_DIGEST);
        if (V5_DIGEST.equals(digest))
            return List.of(V5_DIGEST, V4_DIGEST, V3_DIGEST, V2_DIGEST, V1_DIGEST);
        if (V6_DIGEST.equals(digest))
            return List.of(V6_DIGEST, V5_DIGEST, V4_DIGEST, V3_DIGEST, V2_DIGEST, V1_DIGEST);
        return List.of(
                digest, V6_DIGEST, V5_DIGEST, V4_DIGEST, V3_DIGEST, V2_DIGEST, V1_DIGEST);
    }

    public int maxToolSteps() {
        return maxSteps;
    }

    public boolean hasTools(String role) {
        return tools.values().stream().anyMatch(t -> t.roles().contains(role));
    }

    /** Read-only tool IDs permitted to the role, in catalog order. */
    public List<String> toolIds(String role) {
        return toolIds(List.of(role));
    }

    /** Union of the read-only tool IDs permitted to any role, in catalog order. */
    public List<String> toolIds(Collection<String> roles) {
        if (roles.isEmpty()) return List.of();
        return tools.entrySet().stream()
                .filter(t -> t.getValue().roles().stream().anyMatch(roles::contains))
                .map(Map.Entry::getKey)
                .toList();
    }

    public boolean permitsAny(Collection<String> roles, String id) {
        if (id == null || roles.isEmpty()) return false;
        Entry entry = tools.get(id);
        return entry != null && entry.roles().stream().anyMatch(roles::contains);
    }

    public boolean permits(String role, String id) {
        return id != null && tools.containsKey(id) && tools.get(id).roles().contains(role);
    }

    public void validate(String role, String id, JsonNode args) {
        if (!available())
            throw new BusinessException(
                    "TOOL_CATALOG_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "查询工具目录不可用");
        if (!permits(role, id))
            throw new BusinessException("TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无此查询工具");
        JsonNode schema = tools.get(id).schema();
        if (args == null || !args.isObject()) throw invalid();
        for (var key : schema.path("required")) if (!args.has(key.asText())) throw invalid();
        var keys = args.fieldNames();
        while (keys.hasNext()) {
            String key = keys.next();
            JsonNode shape = schema.path("properties").get(key);
            if (shape == null || !valid(shape, args.get(key))) throw invalid();
        }
    }

    /** Validates against any admitted role that may use the tool (multi-role union). */
    public void validateAny(Collection<String> roles, String id, JsonNode args) {
        String role = roles.stream().filter(candidate -> permits(candidate, id)).findFirst()
                .orElseThrow(() -> new BusinessException(
                        "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无此查询工具"));
        validate(role, id, args);
    }

    private static boolean integer(JsonNode value, int min, int max) {
        return value != null
                && value.isIntegralNumber()
                && value.canConvertToInt()
                && value.intValue() >= min
                && value.intValue() <= max;
    }

    private static boolean valid(JsonNode shape, JsonNode v) {
        return switch (shape.path("type").asText()) {
            case "integer" ->
                    integer(v, shape.get("minimum").intValue(), shape.get("maximum").intValue());
            case "string" -> {
                if (!v.isTextual() || v.asText().isBlank()) yield false;
                String s = v.textValue();
                int length = s.codePointCount(0, s.length());
                if (shape.has("enum")) {
                    boolean match = false;
                    for (var item : shape.get("enum")) if (item.equals(v)) match = true;
                    if (!match) yield false;
                }
                yield (!shape.has("pattern") || s.matches(shape.get("pattern").asText()))
                        && length >= shape.path("minLength").asInt(0)
                        && length <= shape.path("maxLength").asInt(Integer.MAX_VALUE);
            }
            case "boolean" -> v.isBoolean();
            case "array" -> {
                if (!v.isArray()
                        || v.size() < shape.get("minItems").intValue()
                        || v.size() > shape.get("maxItems").intValue()) yield false;
                Set<JsonNode> seen = new HashSet<>();
                boolean ok = true;
                for (var item : v)
                    if (!valid(shape.get("items"), item) || !seen.add(item)) {
                        ok = false;
                        break;
                    }
                yield ok;
            }
            default -> false;
        };
    }

    public static BusinessException invalid() {
        return new BusinessException(
                "INVALID_TOOL_ARGUMENT", HttpStatus.UNPROCESSABLE_ENTITY, "工具参数需要澄清");
    }
}
