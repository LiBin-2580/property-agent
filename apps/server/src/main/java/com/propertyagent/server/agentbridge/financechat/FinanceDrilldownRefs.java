package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Short-lived opaque capabilities. No records of names, bills or financial values are persisted.
 */
@Component
class FinanceDrilldownRefs {
    private static final long LIFETIME_SECONDS = 600;
    private static final int NONCE_BYTES = 12, TAG_BYTES = 16;
    private static final int GROUP_BYTES = 24, CHOICE_BYTES = 64;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final Clock clock;

    FinanceDrilldownRefs(
            Clock clock,
            @Value("${service-auth.active-secret:dev-placeholder-key}") String secret) {
        this.clock = clock;
        if (secret.isBlank() || "dev-placeholder-key".equals(secret.strip())) {
            this.key = null;
            return;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            this.key =
                    new SecretKeySpec(
                            mac.doFinal(
                                    "property-agent/T02/bill-selection/v1"
                                            .getBytes(StandardCharsets.UTF_8)),
                            "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("账单引用密钥初始化失败", e);
        }
    }

    record Scope(TenantContext staff, UUID turnId, String session) {
        byte[] associatedData(String purpose) {
            return ("t02/v1/"
                            + purpose
                            + "/"
                            + staff.tenantId()
                            + "/"
                            + staff.communityId()
                            + "/"
                            + staff.operatorId()
                            + "/"
                            + turnId
                            + "/"
                            + session)
                    .getBytes(StandardCharsets.UTF_8);
        }
    }

    record Choice(UUID payerId, UUID billId, long version, UUID bindingId) {}

    String group(Scope scope, UUID payerId) {
        var content = payload(GROUP_BYTES);
        putId(content, payerId);
        return seal(scope, "group", content);
    }

    UUID openGroup(Scope scope, String token) {
        return readId(open(scope, "group", token, GROUP_BYTES));
    }

    String choice(Scope scope, UUID payerId, UUID billId, long version, UUID bindingId) {
        var content = payload(CHOICE_BYTES);
        putId(content, payerId);
        putId(content, billId);
        content.putLong(version);
        putId(content, bindingId);
        return seal(scope, "choice", content);
    }

    Choice openChoice(Scope scope, String token) {
        var data = open(scope, "choice", token, CHOICE_BYTES);
        return new Choice(readId(data), readId(data), data.getLong(), readId(data));
    }

    private static void putId(ByteBuffer target, UUID id) {
        target.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID readId(ByteBuffer source) {
        return new UUID(source.getLong(), source.getLong());
    }

    private ByteBuffer payload(int size) {
        return ByteBuffer.allocate(size)
                .putLong(clock.instant().getEpochSecond() + LIFETIME_SECONDS);
    }

    private Cipher cipher(int mode, byte[] nonce, byte[] associatedData)
            throws GeneralSecurityException {
        if (key == null)
            throw new BusinessException(
                    "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "账单选择暂不可用");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
        cipher.updateAAD(associatedData);
        return cipher;
    }

    private String seal(Scope scope, String purpose, ByteBuffer content) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            var cipher = cipher(Cipher.ENCRYPT_MODE, nonce, scope.associatedData(purpose));
            byte[] encrypted = cipher.doFinal(content.array());
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(
                            ByteBuffer.allocate(nonce.length + encrypted.length)
                                    .put(nonce)
                                    .put(encrypted)
                                    .array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("账单引用签发失败", e);
        }
    }

    private ByteBuffer open(Scope scope, String purpose, String token, int size) {
        if (token == null || token.length() > 256) throw invalid();
        try {
            byte[] raw = Base64.getUrlDecoder().decode(token);
            if (raw.length != NONCE_BYTES + size + TAG_BYTES
                    || !Base64.getUrlEncoder().withoutPadding().encodeToString(raw).equals(token))
                throw invalid();
            byte[] nonce = new byte[NONCE_BYTES];
            ByteBuffer.wrap(raw).get(nonce);
            var cipher = cipher(Cipher.DECRYPT_MODE, nonce, scope.associatedData(purpose));
            var content =
                    ByteBuffer.wrap(cipher.doFinal(raw, NONCE_BYTES, raw.length - NONCE_BYTES));
            long remaining = content.getLong() - clock.instant().getEpochSecond();
            if (remaining <= 0 || remaining > LIFETIME_SECONDS) throw invalid();
            return content;
        } catch (IllegalArgumentException | AEADBadTagException invalidToken) {
            throw invalid();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("账单引用解读失败", e);
        }
    }

    static BusinessException invalid() {
        return new BusinessException(
                "FINANCE_SELECTION_CHANGED", HttpStatus.CONFLICT, "当前选择已失效，请返回查询结果重新选择。");
    }
}
