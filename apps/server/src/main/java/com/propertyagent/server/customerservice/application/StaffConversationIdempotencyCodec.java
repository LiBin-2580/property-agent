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

/** 23.b 专属物理 Key 与请求指纹规范化，不复用其他 writer 的指纹语义。 */
@Component
public class StaffConversationIdempotencyCodec {

    public static final String OPERATION_ID = "createStaffConversation";
    public static final String KEY_PREFIX = "createStaffConversation:v1:";
    public static final int PHYSICAL_KEY_LENGTH = 91;

    private final ObjectMapper objectMapper;

    public StaffConversationIdempotencyCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Tenant/Community/actor/operation/raw Key 语义域经 SHA-256 映射到 VARCHAR(128) 内。
     * 前缀 ASCII 长 27，摘要小写十六进制长 64，完整物理 Key 长 91。
     */
    public String physicalKey(UUID tenantId, UUID communityId, UUID actorId, String rawKey) {
        String digest = sha256(canonicalJson(List.of("v1", tenantId.toString(), communityId.toString(),
                "STAFF", actorId.toString(), OPERATION_ID, rawKey)));
        String key = KEY_PREFIX + digest;
        if (key.length() != PHYSICAL_KEY_LENGTH) {
            throw new IllegalStateException("createStaffConversation 物理幂等键长度不为 91");
        }
        return key;
    }

    /** channel 与 unitId 均参与指纹；unitId 缺省和 null 统一编码为 JSON null。 */
    public String requestHash(UUID ownerAccountId, UUID unitId, String channel, String content) {
        return sha256(canonicalJson(Arrays.asList("v1", ownerAccountId.toString(),
                unitId == null ? null : unitId.toString(), channel, content)));
    }

    private String canonicalJson(List<?> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (JacksonException exception) {
            throw new IllegalStateException("客服会话幂等规范化失败", exception);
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
