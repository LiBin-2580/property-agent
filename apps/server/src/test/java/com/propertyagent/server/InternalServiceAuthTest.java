package com.propertyagent.server;

import com.propertyagent.server.shared.HmacServiceAuthFilter;
import com.propertyagent.server.shared.NonceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * serviceAuth 契约测试（TEST-CON-004，ADR-013 验证条件 1）。
 *
 * <p>纯单元测试（不启动 Spring 容器）：直接驱动 {@link HmacServiceAuthFilter}，
 * 覆盖合法签名 200（放行）、缺头/过期时间戳/重复 Nonce/错误密钥/篡改 PATH
 * → 401 code=UNAUTHENTICATED、双密钥宽限期语义。</p>
 */
class InternalServiceAuthTest {

    private static final String ACTIVE_SECRET = "dev-placeholder-key";
    private static final String PREVIOUS_SECRET = "previous-secret-2026";
    private static final String PATH = "/internal/healthz";

    private HmacServiceAuthFilter filter;

    @BeforeEach
    void setUp() {
        filter = new HmacServiceAuthFilter(new NonceStore(), ACTIVE_SECRET, PREVIOUS_SECRET);
    }

    @Test
    void validSignaturePassesThrough() throws Exception {
        MockHttpServletResponse response = invoke(signedRequest("GET", PATH, ACTIVE_SECRET));
        assertEquals(200, response.getStatus());
    }

    @Test
    void previousSecretAcceptedWithinGracePeriod() throws Exception {
        MockHttpServletResponse response = invoke(signedRequest("GET", PATH, PREVIOUS_SECRET));
        assertEquals(200, response.getStatus());
    }

    @Test
    void missingHeadersReturns401Unauthenticated() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", PATH);
        MockHttpServletResponse response = invoke(request);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":\"UNAUTHENTICATED\""));
    }

    @Test
    void expiredTimestampReturns401() throws Exception {
        MockHttpServletResponse response =
                invoke(signedRequest("GET", PATH, ACTIVE_SECRET, 1_600_000_000L, UUID.randomUUID().toString()));
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":\"UNAUTHENTICATED\""));
    }

    @Test
    void wrongSecretReturns401() throws Exception {
        MockHttpServletResponse response = invoke(signedRequest("GET", PATH, "wrong-secret"));
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":\"UNAUTHENTICATED\""));
    }

    @Test
    void tamperedPathReturns401() throws Exception {
        // 签名基于 /internal/other，实际请求路径为 /internal/healthz → 验签必须失败
        MockHttpServletRequest request = signedRequest("GET", "/internal/other", ACTIVE_SECRET);
        request.setRequestURI(PATH);
        MockHttpServletResponse response = invoke(request);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":\"UNAUTHENTICATED\""));
    }

    @Test
    void duplicateNonceReturns401OnSecondUse() throws Exception {
        String nonce = UUID.randomUUID().toString();
        assertEquals(200, invoke(signedRequest("GET", PATH, ACTIVE_SECRET, nonce)).getStatus());
        MockHttpServletResponse second = invoke(signedRequest("GET", PATH, ACTIVE_SECRET, nonce));
        assertEquals(401, second.getStatus());
        assertTrue(second.getContentAsString().contains("\"code\":\"UNAUTHENTICATED\""));
    }

    @Test
    void nonInternalPathSkipsFilter() throws Exception {
        AtomicBoolean chained = new AtomicBoolean(false);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                chained.set(true);
            }
        });
        assertTrue(chained.get(), "非 /internal/* 路径必须直接放行");
        assertEquals(200, response.getStatus());
    }

    @Test
    void validRequestReachesChain() throws Exception {
        AtomicBoolean chained = new AtomicBoolean(false);
        MockHttpServletRequest request = signedRequest("GET", PATH, ACTIVE_SECRET);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                chained.set(true);
            }
        });
        assertTrue(chained.get(), "验签通过后必须继续过滤器链");
        assertFalse(response.getContentAsString().contains("UNAUTHENTICATED"));
    }

    private MockHttpServletResponse invoke(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletRequest signedRequest(String method, String path, String secret) {
        return signedRequest(method, path, secret, Instant.now().getEpochSecond(),
                UUID.randomUUID().toString());
    }

    private static MockHttpServletRequest signedRequest(
            String method, String path, String secret, String nonce) {
        return signedRequest(method, path, secret, Instant.now().getEpochSecond(), nonce);
    }

    private static MockHttpServletRequest signedRequest(
            String method, String path, String secret, long timestamp, String nonce) {
        String bodyHash = sha256Hex(new byte[0]);
        String signatureString = String.format("%s\n%s\n%d\n%s\n%s",
                method, path, timestamp, nonce, bodyHash);
        String signature = hmacHex(secret, signatureString);
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.addHeader("X-Service-Id", "agent-runtime");
        request.addHeader("X-Timestamp", String.valueOf(timestamp));
        request.addHeader("X-Nonce", nonce);
        request.addHeader("X-Body-Hash", bodyHash);
        request.addHeader("Authorization", signature);
        return request;
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
