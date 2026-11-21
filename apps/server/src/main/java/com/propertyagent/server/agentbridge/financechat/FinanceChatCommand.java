package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.shared.BusinessException;

import org.springframework.http.HttpStatus;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

record FinanceChatCommand(String mode, String question, UUID source) {
    private static final ObjectReader JSON =
            JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build()
                    .reader();

    static JsonNode object(String raw) {
        if (raw == null || raw.length() > 4096) throw invalid();
        JsonNode body;
        try {
            body = JSON.readTree(raw);
        } catch (JacksonException e) {
            throw invalid();
        }
        if (body == null || !body.isObject()) throw invalid();
        return body;
    }

    static FinanceChatCommand parse(String raw) {
        var body = object(raw);
        String mode = text(body, "mode");
        if ("RETRY".equals(mode) && body.size() == 2) {
            return new FinanceChatCommand(mode, null, uuid(text(body, "retryOfTurnId")));
        }
        if (!"ASK".equals(mode) || body.size() != (body.has("sourceTurnId") ? 3 : 2))
            throw invalid();
        String question = text(body, "question");
        if (question.isBlank() || question.codePointCount(0, question.length()) > 300)
            throw invalid();
        UUID source = body.has("sourceTurnId") ? uuid(text(body, "sourceTurnId")) : null;
        return new FinanceChatCommand(mode, question, source);
    }

    static String text(JsonNode body, String key) {
        if (!body.path(key).isTextual()) throw invalid();
        return body.path(key).asString();
    }

    static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // All invalid fields have the same public response.
        }
        throw invalid();
    }

    static BusinessException invalid() {
        return new BusinessException(
                "VALIDATION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY, "请检查财务对话参数");
    }
}
