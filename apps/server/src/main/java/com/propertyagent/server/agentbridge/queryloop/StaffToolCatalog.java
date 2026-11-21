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
    public static final String TASKS = "fin.collection.tasks";
    private static final Set<String> KNOWN = Set.of(UNPAID, RECEIPTS, TASKS);
    private static final String RESOURCE = "staff_tool_catalog.json";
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
                    || !"staff-query-tools-v1".equals(doc.path("version").textValue())
                    || !integer(doc.path("maxToolSteps"), 1, 6)
                    || !doc.path("tools").isArray()) throw new IOException();
            Map<String, JsonNode> knownShapes = new HashMap<>();
            trusted.path("tools")
                    .forEach(t -> knownShapes.put(t.path("toolId").asText(), t.path("parameters")));
            Map<String, Entry> entries = new HashMap<>();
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
                            || !Set.of("ROLE-001", "ROLE-003").contains(role.asText())
                            || !roles.add(role.asText())) throw new IOException();
                }
                if (roles.isEmpty()
                        || entries.putIfAbsent(
                                        id, new Entry(Set.copyOf(roles), t.get("parameters")))
                                != null) throw new IOException();
            }
            if (!entries.keySet().equals(KNOWN)) throw new IOException();
            loaded = Map.copyOf(entries);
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

    private static boolean closedSchema(String id, JsonNode schema) {
        var allowed =
                switch (id) {
                    case UNPAID -> Set.of("period", "minArrearsDays");
                    case RECEIPTS -> Set.of("period");
                    case TASKS -> Set.of("billNos", "status");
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
        if (!required.equals(RECEIPTS.equals(id) ? Set.of("period") : Set.of())) return false;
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
        return true;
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
        return "staff-query-tools-v1";
    }

    public String digest() {
        return digest;
    }

    public int maxToolSteps() {
        return maxSteps;
    }

    public boolean hasTools(String role) {
        return tools.values().stream().anyMatch(t -> t.roles().contains(role));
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
