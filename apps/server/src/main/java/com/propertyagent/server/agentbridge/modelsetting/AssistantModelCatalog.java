package com.propertyagent.server.agentbridge.modelsetting;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class AssistantModelCatalog {
    public static final Pattern MODEL = Pattern.compile("deepseek-[a-z0-9][a-z0-9._-]{0,70}");
    private static final Logger log = LoggerFactory.getLogger(AssistantModelCatalog.class);
    private final Map<String, Entry> entries;

    public AssistantModelCatalog(@Value("${P017_MODEL_CATALOG_PATH:}") String filename) {
        Map<String, Entry> loaded;
        try {
            loaded = readEntries(filename);
        } catch (IOException | InvalidPathException | SecurityException invalid) {
            // Parser messages can contain input data and filesystem paths.
            log.error(
                    "assistant_model_catalog_unavailable type={}",
                    invalid.getClass().getSimpleName());
            loaded = Map.of();
        }
        entries = loaded;
    }

    boolean available() {
        return !entries.isEmpty();
    }

    private static Map<String, Entry> readEntries(String filename) throws IOException {
        if (filename == null) throw new IOException("Missing model catalog path");
        Map<String, Entry> entries = new LinkedHashMap<>();
        var mapper =
                JsonMapper.builder()
                        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .build();
        try (var source =
                filename.isBlank()
                        ? new ClassPathResource("model_catalog.json").getInputStream()
                        : Files.newInputStream(Path.of(filename))) {
            var tree = mapper.readTree(source);
            if (tree != null
                    && tree.isObject()
                    && tree.has("defaultModel")
                    && tree.get("defaultModel").isNull()) {
                throw new IOException("Explicit null default model");
            }
            var document = tree == null ? null : mapper.treeToValue(tree, Catalog.class);
            if (document == null
                    || document.models() == null
                    || document.models().isEmpty()
                    || document.models().size() > 50) {
                throw new IOException("Invalid assistant model catalog size");
            }
            for (var entry : document.models()) {
                if (entry == null
                        || entry.modelId() == null
                        || !MODEL.matcher(entry.modelId()).matches()
                        || entry.displayName() == null
                        || entry.displayName().isBlank()
                        || entry.displayName().length() > 80
                        || entry.state() == null
                        || !Set.of("ACTIVE", "DRAINING", "REVOKED").contains(entry.state())
                        || entry.supportsTools() == null
                        || entry.maxOutputTokens() == null
                        || entry.maxOutputTokens() < 1
                        || entries.putIfAbsent(entry.modelId(), entry) != null) {
                    throw new IOException("Invalid assistant model catalog entry");
                }
            }
            if (document.defaultModel() != null && !entries.containsKey(document.defaultModel()))
                throw new IOException("Unknown catalog default");
        }
        return Collections.unmodifiableMap(entries);
    }

    public List<Choice> choices() {
        return entries.values().stream()
                .filter(e -> admissible(e.modelId()))
                .map(e -> new Choice(e.modelId(), e.displayName()))
                .toList();
    }

    public boolean admissible(String id) {
        var entry = entries.get(id);
        return entry != null
                && entry.supportsTools()
                && entry.maxOutputTokens() >= 128
                && "ACTIVE".equals(entry.state());
    }

    /** DRAINING changes new admission, not the capabilities of an existing binding. */
    String capabilityFingerprint(String id) {
        var entry = entries.get(id);
        if (entry == null) return null;
        String fields =
                "p017-capabilities-v1\n"
                        + id
                        + "\n"
                        + entry.supportsTools()
                        + "\n"
                        + entry.maxOutputTokens();
        try {
            return java.util.HexFormat.of()
                    .formatHex(
                            java.security.MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            fields.getBytes(
                                                    java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public boolean permitsDiagnostic(String id) {
        var entry = entries.get(id);
        return entry != null && entry.maxOutputTokens() >= 16 && !"REVOKED".equals(entry.state());
    }

    public boolean permitsExisting(String id) {
        var entry = entries.get(id);
        return entry != null
                && entry.supportsTools()
                && entry.maxOutputTokens() >= 128
                && !"REVOKED".equals(entry.state());
    }

    public boolean allowsNewDiagnostic(String id) {
        return permitsDiagnostic(id) && "ACTIVE".equals(entries.get(id).state());
    }

    /** The query loop requests structured text decisions, with a 1024-token output budget. */
    public boolean permitsQueryLoop(String id, boolean admission) {
        var entry = entries.get(id);
        return entry != null && entry.maxOutputTokens() >= 1024
                && (admission ? "ACTIVE".equals(entry.state()) : !"REVOKED".equals(entry.state()));
    }

    record Catalog(String defaultModel, List<Entry> models) {}

    record Entry(
            String modelId,
            String displayName,
            String state,
            Boolean supportsTools,
            Integer maxOutputTokens) {}

    public record Choice(String modelId, String displayName) {}
}
