package com.propertyagent.server.customerservice.dto;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 员工新建客服会话请求；显式拒绝 OpenAPI additionalProperties=false 之外的字段。 */
public record StaffConversationCreateRequest(UUID ownerAccountId, UUID unitId, String channel, String content) {

    private static final Set<String> FIELDS = Set.of("ownerAccountId", "unitId", "channel", "content");
    private static final Set<String> CHANNELS = Set.of("PHONE", "WECHAT", "OFFLINE", "OTHER");

    public static StaffConversationCreateRequest parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("请求体必须是 JSON 对象");
        }
        Set<String> unknown = new HashSet<>();
        for (var entry : body.properties()) {
            String name = entry.getKey();
            if (!FIELDS.contains(name)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw invalid("请求体包含未知字段");
        }

        UUID ownerAccountId = requiredUuid(body, "ownerAccountId");
        UUID unitId = optionalUuid(body, "unitId");
        JsonNode channelNode = body.get("channel");
        if (channelNode == null || !channelNode.isTextual() || !CHANNELS.contains(channelNode.stringValue())) {
            throw invalid("channel 无效");
        }
        JsonNode contentNode = body.get("content");
        if (contentNode == null || !contentNode.isTextual()) {
            throw invalid("content 必须是字符串");
        }
        String content = contentNode.stringValue();
        if (content.isBlank() || content.length() > 4000) {
            throw invalid("content 必须为 1 到 4000 个非空白字符");
        }
        return new StaffConversationCreateRequest(ownerAccountId, unitId, channelNode.stringValue(), content);
    }

    private static UUID requiredUuid(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) {
            throw invalid(field + " 必须是 UUID");
        }
        try {
            return UUID.fromString(value.stringValue());
        } catch (IllegalArgumentException exception) {
            throw invalid(field + " 必须是 UUID");
        }
    }

    private static UUID optionalUuid(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid(field + " 必须是 UUID");
        }
        try {
            return UUID.fromString(value.stringValue());
        } catch (IllegalArgumentException exception) {
            throw invalid(field + " 必须是 UUID");
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, detail);
    }
}
