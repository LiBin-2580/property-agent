package com.propertyagent.server.agentbridge.queryloop;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Short-lived input only for explicit retries of a verified failed run. Never logged or exposed on
 * reads.
 */
@Component
public class LoopRetryInput {
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public LoopRetryInput(@Value("${service-auth.active-secret:dev-placeholder-key}") String secret)
            throws GeneralSecurityException {
        if (secret.isBlank() || secret.strip().equals("dev-placeholder-key")) {
            key = null;
            return;
        }
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        key =
                new SecretKeySpec(
                        mac.doFinal(
                                "property-agent/T04/retry-input/v1"
                                        .getBytes(StandardCharsets.UTF_8)),
                        "AES");
    }

    private Cipher cipher(int mode, byte[] nonce, TenantContext scope, UUID turn)
            throws GeneralSecurityException {
        if (key == null)
            throw new BusinessException(
                    "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "查询服务签名尚未配置");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(
                (scope.tenantId()
                                + "/"
                                + scope.communityId()
                                + "/"
                                + scope.operatorId()
                                + "/"
                                + turn)
                        .getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }

    public byte[] seal(String question, TenantContext scope, UUID turn) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            byte[] encrypted =
                    cipher(Cipher.ENCRYPT_MODE, nonce, scope, turn)
                            .doFinal(question.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("无法保护重试输入", failure);
        }
    }

    public String open(byte[] bytes, TenantContext scope, UUID turn) {
        try {
            if (bytes == null || bytes.length < 29) throw new GeneralSecurityException();
            var nonce = java.util.Arrays.copyOf(bytes, 12);
            return new String(
                    cipher(Cipher.DECRYPT_MODE, nonce, scope, turn)
                            .doFinal(bytes, 12, bytes.length - 12),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException failure) {
            throw new BusinessException(
                    "RETRY_INPUT_UNAVAILABLE", HttpStatus.CONFLICT, "原轮重试内容已失效，请重新提问");
        }
    }
}
