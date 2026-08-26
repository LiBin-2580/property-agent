package com.propertyagent.server.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;

/**
 * serviceAuth 内部服务认证过滤器（ADR-013 / API Contract securitySchemes.serviceAuth）。
 *
 * <p>仅保护 {@code /internal/*} 端点：校验 X-Service-Id、X-Timestamp（±5 分钟）、
 * X-Nonce（去重 ≥10 分钟）、X-Body-Hash 与 Authorization（HMAC-SHA256 裸 hex，
 * 双密钥：ACTIVE 必填、PREVIOUS 用于 24 小时轮换宽限期）。失败统一
 * 401 {@code code=UNAUTHENTICATED} 并写安全审计，不泄露内部细节。</p>
 *
 * <p>P002 预告、P006-M4-2 正式落地：带 body 的内部端点（如 POST 工具端点）验签时
 * 会读取输入流。使用 {@link ReusableBodyRequestWrapper} 包装请求，确保验签读 body
 * 后 controller 仍可正常读取。GET 等无 body 请求不受影响。</p>
 */
@Component
public class HmacServiceAuthFilter extends OncePerRequestFilter {

    private static final Logger AUDIT = LoggerFactory.getLogger("security.audit");

    private static final String INTERNAL_PREFIX = "/internal/";
    private static final int MAX_CLOCK_SKEW_SECONDS = 300;
    private static final Set<String> TRUSTED_SERVICE_IDS = Set.of("java-api", "agent-runtime");
    private static final String SIGNATURE_TEMPLATE = "%s\n%s\n%d\n%s\n%s";
    private static final String UNAUTHENTICATED_BODY = """
            {"type":"about:blank","title":"Unauthorized","status":401,"detail":"unauthenticated","code":"UNAUTHENTICATED"}""";

    private final NonceStore nonceStore;
    private final String activeSecret;
    private final String previousSecret;

    /**
     * 构造过滤器；密钥来自 Spring 配置（service-auth.*，由环境变量注入），
     * 测试可直接传入占位密钥构造。
     */
    public HmacServiceAuthFilter(
            NonceStore nonceStore,
            @Value("${service-auth.active-secret}") String activeSecret,
            @Value("${service-auth.previous-secret:}") String previousSecret) {
        this.nonceStore = nonceStore;
        this.activeSecret = activeSecret;
        this.previousSecret = previousSecret;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(INTERNAL_PREFIX);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        // 包装请求，确保验签读 body 后 controller 仍可正常读取
        ReusableBodyRequestWrapper wrapper = new ReusableBodyRequestWrapper(request);
        try {
            verify(wrapper);
        } catch (ServiceAuthException ex) {
            AUDIT.warn("service_auth_rejected service={} reason={} path={}",
                    first(request.getHeader("X-Service-Id")), ex.reason(), request.getRequestURI());
            writeUnauthenticated(response);
            return;
        }
        filterChain.doFilter(wrapper, response);
    }

    private void verify(HttpServletRequest request) throws IOException {
        String serviceId = request.getHeader("X-Service-Id");
        String timestampRaw = request.getHeader("X-Timestamp");
        String nonce = request.getHeader("X-Nonce");
        String bodyHash = request.getHeader("X-Body-Hash");
        String signature = request.getHeader("Authorization");

        if (serviceId == null || !TRUSTED_SERVICE_IDS.contains(serviceId)) {
            throw new ServiceAuthException("untrusted_service_id");
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(first(timestampRaw));
        } catch (NumberFormatException ex) {
            throw new ServiceAuthException("invalid_timestamp");
        }
        if (Math.abs(Instant.now().getEpochSecond() - timestamp) > MAX_CLOCK_SKEW_SECONDS) {
            throw new ServiceAuthException("clock_skew_exceeded");
        }
        if (nonce == null || !nonceStore.checkAndRegister(nonce)) {
            throw new ServiceAuthException("duplicate_nonce");
        }
        byte[] bodyBytes = request.getInputStream().readAllBytes();
        String expectedBodyHash = sha256Hex(bodyBytes);
        if (!constantTimeEquals(expectedBodyHash, first(bodyHash))) {
            throw new ServiceAuthException("body_hash_mismatch");
        }
        String signatureString = String.format(SIGNATURE_TEMPLATE,
                request.getMethod(), request.getRequestURI(), timestamp, nonce, bodyHash);
        if (!matchesAnySecret(signatureString, first(signature))) {
            throw new ServiceAuthException("signature_mismatch");
        }
    }

    private boolean matchesAnySecret(String signatureString, String provided) {
        if (hmacHex(activeSecret, signatureString).equals(provided)) {
            return true;
        }
        return previousSecret != null && !previousSecret.isBlank()
                && hmacHex(previousSecret, signatureString).equals(provided);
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

    private static boolean constantTimeEquals(String a, String b) {
        return java.security.MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private static String first(String value) {
        return value == null ? "" : value;
    }

    private static void writeUnauthenticated(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(UNAUTHENTICATED_BODY);
    }
}
