package com.propertyagent.server.knowledge.application;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 知识文档导入专用幂等键与载荷指纹编码，不依赖其他业务模块内部实现。 */
@Component
public final class DocumentImportKeyCodec {

    public static final String OPERATION_ID = "importKnowledgeDocument";
    private static final String KEY_PREFIX = "importKnowledgeDocument:v1:";
    private static final int MAX_RAW_KEY_LENGTH = 64;
    private static final int PHYSICAL_KEY_LENGTH = 91;

    public String normalizeRawKey(String rawKey) {
        if (rawKey == null) {
            throw new IllegalArgumentException("Idempotency-Key 不能为空");
        }
        String normalized = rawKey.strip();
        if (normalized.isEmpty() || normalized.length() > MAX_RAW_KEY_LENGTH
                || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Idempotency-Key 无效");
        }
        return normalized;
    }

    public String physicalKey(UUID tenantId, UUID communityId, UUID actorId,
                              String operationId, String rawKey) {
        String normalizedKey = normalizeRawKey(rawKey);
        String digest = sha256Hex(encodeFields(
                tenantId.toString(), communityId.toString(), actorId.toString(), operationId, normalizedKey));
        String result = KEY_PREFIX + digest;
        if (result.length() != PHYSICAL_KEY_LENGTH) {
            throw new IllegalStateException("导入幂等键长度不符合持久模型");
        }
        return result;
    }

    public String requestFingerprint(String fileSha256, String sourceFormat, long fileSize,
                                     String title, String category) {
        return sha256Hex(encodeFields(fileSha256, sourceFormat, Long.toString(fileSize),
                normalizeText(title), category == null ? "" : normalizeText(category)));
    }

    public static String normalizeText(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
    }

    private static byte[] encodeFields(String... values) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                for (String value : values) {
                    byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
                    out.writeInt(encoded.length);
                    out.write(encoded);
                }
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("载荷规范化失败", impossible);
        }
    }

    private static String sha256Hex(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", impossible);
        }
    }
}
