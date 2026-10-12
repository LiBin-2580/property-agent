package com.propertyagent.server.customerservice.application;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** 23.c 专属幂等物理键与首次来源指纹编码。 */
@Component
public class ConversationWorkOrderIdempotencyCodec {

    public static final String OPERATION_ID = "createWorkOrderFromConversation";
    public static final String KEY_PREFIX = "createWorkOrderFromConversation:v1:";
    public static final int PHYSICAL_KEY_LENGTH = 99;
    public static final int SOURCE_FINGERPRINT_VERSION = 1;

    private final ObjectMapper objectMapper;

    public ConversationWorkOrderIdempotencyCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 将可信 Tenant/Community/actor/operation 与原始客户端 Key 映射到共享表 VARCHAR(128)。 */
    public String physicalKey(UUID tenantId, UUID communityId, UUID actorId, String rawKey) {
        String key = KEY_PREFIX + sha256(canonicalJson(List.of("v1", tenantId.toString(),
                communityId.toString(), "STAFF", actorId.toString(), OPERATION_ID, rawKey)));
        if (key.length() != PHYSICAL_KEY_LENGTH) {
            throw new IllegalStateException("createWorkOrderFromConversation 物理幂等键长度不为 99");
        }
        return key;
    }

    /** 比较 B01 校验后的四字段；UUID 使用标准文本，category 缺省以 JSON null 编码。 */
    public String sourceFingerprint(UUID unitId, String category, String description, String contactPhone) {
        return sha256(canonicalJson(Arrays.asList("v1", unitId.toString(), category,
                description, contactPhone)));
    }

    /** 同作用域 Key 的完整载荷哈希还绑定操作、会话和来源消息。 */
    public String requestHash(UUID conversationId, UUID sourceMessageId, UUID unitId,
                              String category, String description, String contactPhone) {
        return sha256(canonicalJson(Arrays.asList("v1", OPERATION_ID, conversationId.toString(),
                sourceMessageId.toString(), unitId.toString(), category, description, contactPhone)));
    }

    private String canonicalJson(List<?> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (JacksonException exception) {
            throw new IllegalStateException("客服转单幂等规范化失败", exception);
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 JRE 不支持 SHA-256", exception);
        }
    }
}
