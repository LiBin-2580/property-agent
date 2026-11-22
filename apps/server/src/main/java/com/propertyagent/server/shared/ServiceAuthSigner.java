package com.propertyagent.server.shared;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * serviceAuth 签名器（Java → Runtime 方向，ADR-013）。
 *
 * <p>算法与 {@code agent-runtime/src/service_auth/signing.py} 完全一致：
 * 签名串 {@code "{METHOD}\n{PATH}\n{timestamp}\n{nonce}\n{body_hash}"},
 * HMAC-SHA256 裸 hex（小写，HexFormat 默认小写与 Python hexdigest 一致）；
 * GET 无 body 时 body_hash = SHA-256("")。</p>
 *
 * <p>密钥复用 {@code service-auth.active-secret} 配置（与 HmacServiceAuthFilter 同源）；
 * 签名侧恒用 active，previous 用于轮换验证期接收（注释说明）。</p>
 */
@Component
public class ServiceAuthSigner {

    private static final String SERVICE_ID = "java-api";
    private static final String SIGNATURE_TEMPLATE = "%s\n%s\n%d\n%s\n%s";

    private final String activeSecret;
    private final String previousSecret;

    public ServiceAuthSigner(String activeSecret) {
        this(activeSecret, "");
    }

    @Autowired
    public ServiceAuthSigner(
            @Value("${service-auth.active-secret:dev-placeholder-key}") String activeSecret,
            @Value("${service-auth.previous-secret:}") String previousSecret) {
        this.activeSecret = activeSecret;
        this.previousSecret = previousSecret;
    }

    /** Verifies a Runtime response bound to the exact bytes and originating signed request. */
    public boolean verifyResponse(
            String path, byte[] bytes, Map<String, String> request, String signature) {
        if (signature == null || !signature.matches("[0-9a-f]{64}")) return false;
        String message =
                "RESPONSE\n" + path + "\n" + request.get("X-Timestamp") + "\n"
                        + request.get("X-Nonce") + "\n" + sha256Hex(bytes);
        byte[] candidate = HexFormat.of().parseHex(signature);
        return matchesResponse(activeSecret, message, candidate)
                | matchesResponse(previousSecret, message, candidate);
    }

    private static boolean matchesResponse(String secret, String message, byte[] candidate) {
        return !secret.isBlank() && !"dev-placeholder-key".equals(secret.strip())
                && MessageDigest.isEqual(HexFormat.of().parseHex(hmacHex(secret, message)), candidate);
    }

    /**
     * 生成 serviceAuth 五头（X-Service-Id / X-Timestamp / X-Nonce / X-Body-Hash / Authorization）。
     *
     * @param method HTTP 方法（GET/POST/PUT/DELETE）
     * @param path   请求路径（如 /internal/runtime/runs）
     * @param body   请求体字节（GET 时传 null 或空数组）
     * @return 五头 Map
     */
    public Map<String, String> sign(String method, String path, byte[] body) {
        long timestamp = Instant.now().getEpochSecond();
        String nonce = UUID.randomUUID().toString();
        byte[] bodyBytes = (body == null) ? new byte[0] : body;
        String bodyHash = sha256Hex(bodyBytes);

        String signatureString = String.format(SIGNATURE_TEMPLATE,
                method, path, timestamp, nonce, bodyHash);
        String signature = hmacHex(activeSecret, signatureString);

        return Map.of(
                "X-Service-Id", SERVICE_ID,
                "X-Timestamp", String.valueOf(timestamp),
                "X-Nonce", nonce,
                "X-Body-Hash", bodyHash,
                "Authorization", signature
        );
    }

    /**
     * 生成 serviceAuth 五头（供测试固定向量，可注入固定 timestamp/nonce）。
     *
     * @param method    HTTP 方法
     * @param path      请求路径
     * @param body      请求体字节
     * @param timestamp 固定时间戳（Unix 秒）
     * @param nonce     固定 Nonce
     * @return 五头 Map
     */
    public Map<String, String> signWithFixedParams(String method, String path, byte[] body,
                                                    long timestamp, String nonce) {
        byte[] bodyBytes = (body == null) ? new byte[0] : body;
        String bodyHash = sha256Hex(bodyBytes);

        String signatureString = String.format(SIGNATURE_TEMPLATE,
                method, path, timestamp, nonce, bodyHash);
        String signature = hmacHex(activeSecret, signatureString);

        return Map.of(
                "X-Service-Id", SERVICE_ID,
                "X-Timestamp", String.valueOf(timestamp),
                "X-Nonce", nonce,
                "X-Body-Hash", bodyHash,
                "Authorization", signature
        );
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException ex) {
            throw new IllegalStateException("HMAC 初始化失败", ex);
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
