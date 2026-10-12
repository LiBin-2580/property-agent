package com.propertyagent.server.customerservice.dto;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 23.c HTTP 输入校验：区分 category 缺省、显式 JSON null 与空字符串。 */
public record ConversationWorkOrderCreateRequest(UUID sourceMessageId, UUID unitId,
                                                  String category, String description,
                                                  String contactPhone) {

    private static final Set<String> FIELDS =
            Set.of("sourceMessageId", "unitId", "category", "description", "contactPhone");

    /** 在其余字段校验前取来源 ID，以便先完成对象可见性门禁。 */
    public static UUID sourceMessageId(JsonNode body) {
        if (body == null || !body.isObject()) throw invalid("请求体必须是 JSON 对象");
        return requiredUuid(body, "sourceMessageId");
    }

    public static ConversationWorkOrderCreateRequest parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("请求体必须是 JSON 对象");
        }
        Set<String> unknown = new HashSet<>();
        for (var field : body.properties()) {
            if (!FIELDS.contains(field.getKey())) unknown.add(field.getKey());
        }
        if (!unknown.isEmpty()) throw invalid("请求体包含未知字段");

        UUID sourceMessageId = requiredUuid(body, "sourceMessageId");
        UUID unitId = requiredUuid(body, "unitId");
        String category = null;
        JsonNode categoryNode = body.get("category");
        if (categoryNode != null) {
            if (categoryNode.isNull() || !categoryNode.isTextual()) {
                throw invalid("category 省略时可空，显式 null 或非字符串无效");
            }
            category = categoryNode.stringValue();
            if (category.length() > 64) throw invalid("category 最多 64 个字符");
        }

        JsonNode descriptionNode = body.get("description");
        if (descriptionNode == null || !descriptionNode.isTextual()) throw invalid("description 必须是字符串");
        String description = descriptionNode.stringValue();
        if (description.isBlank() || description.length() > 2000) {
            throw invalid("description 必须为 1 到 2000 个非空白字符");
        }

        JsonNode phoneNode = body.get("contactPhone");
        if (phoneNode == null || !phoneNode.isTextual()) throw invalid("contactPhone 必须是字符串");
        String contactPhone = phoneNode.stringValue();
        if (contactPhone.length() > 20 || !contactPhone.matches("^1[3-9]\\d{9}$")) {
            throw invalid("contactPhone 格式无效");
        }
        return new ConversationWorkOrderCreateRequest(sourceMessageId, unitId,
                category, description, contactPhone);
    }

    private static UUID requiredUuid(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) throw invalid(field + " 必须是 UUID");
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
