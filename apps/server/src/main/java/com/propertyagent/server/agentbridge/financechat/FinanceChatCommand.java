package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.shared.BusinessException;

import org.springframework.http.HttpStatus;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

record FinanceChatCommand(
        String mode,
        String question,
        UUID source,
        boolean start,
        UUID conversation,
        String clarificationAnswer) {
    FinanceChatCommand(String mode, String question, UUID source) {
        this(mode, question, source, false, null, null);
    }

    boolean sessionful() {
        return start || conversation != null;
    }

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
        if (!"ASK".equals(mode)) throw invalid();
        boolean start = body.has("startConversation");
        UUID conversation = body.has("conversationId") ? uuid(text(body, "conversationId")) : null;
        UUID source = body.has("sourceTurnId") ? uuid(text(body, "sourceTurnId")) : null;
        boolean clarify = body.has("clarificationAnswer");
        if (start
                && (!body.get("startConversation").isBoolean()
                        || !body.get("startConversation").asBoolean()
                        || conversation != null
                        || source != null)) throw invalid();
        if (clarify && (conversation == null || source == null)) throw invalid();
        if (body.size()
                != 2 + (start ? 1 : 0) + (conversation == null ? 0 : 1) + (source == null ? 0 : 1))
            throw invalid();
        String input = text(body, clarify ? "clarificationAnswer" : "question");
        if (input.isBlank() || input.codePointCount(0, input.length()) > 300) throw invalid();
        return new FinanceChatCommand(
                mode, clarify ? null : input, source, start, conversation, clarify ? input : null);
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
