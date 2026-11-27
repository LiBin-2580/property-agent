package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.ServiceAuthSigner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Java → Runtime 检索调试沙盒无状态调用客户端（serviceAuth，物理零写工具）。
 */
@Component
public class KnowledgeSandboxRuntimeClient {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSandboxRuntimeClient.class);

    static final String NAVIGATE_PATH = "/internal/runtime/knowledge/sandbox-navigate";
    static final String COMPOSE_PATH = "/internal/runtime/knowledge/sandbox-compose";
    private static final int CONNECT_TIMEOUT_MS = 3_000;
    private static final int READ_TIMEOUT_MS = 16_000;
    private static final int MIN_READ_TIMEOUT_MS = 1_000;

    private final String runtimeUrl;
    private final ServiceAuthSigner signer;
    private final ObjectMapper json;

    public KnowledgeSandboxRuntimeClient(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String runtimeUrl,
            ServiceAuthSigner signer,
            ObjectMapper json) {
        this.runtimeUrl = runtimeUrl;
        this.signer = signer;
        this.json = json;
    }

    public NavigateResult navigate(NavigateRequest request) {
        return navigate(request, READ_TIMEOUT_MS);
    }

    public NavigateResult navigate(NavigateRequest request, int readTimeoutMs) {
        JsonNode root = post(NAVIGATE_PATH, request, readTimeoutMs);
        List<String> categories = stringList(root.get("selectedCategories"));
        List<UUID> pageIds = new ArrayList<>();
        JsonNode ids = root.get("selectedPageIds");
        if (ids != null && ids.isArray()) {
            for (JsonNode id : ids) {
                if (id.isTextual()) {
                    try {
                        pageIds.add(UUID.fromString(id.asText()));
                    } catch (IllegalArgumentException ignored) {
                        throw new SandboxRuntimeException("INVALID_MODEL_OUTPUT", "导航返回了非法 pageId");
                    }
                }
            }
        }
        return new NavigateResult(
                root.path("stage").asText(""),
                root.path("matchStatus").asText("NO_MATCH"),
                categories,
                pageIds,
                root.path("reason").asText(""),
                root.path("modelId").asText(""),
                root.path("promptVersion").asText(""));
    }

    public ComposeResult compose(ComposeRequest request) {
        return compose(request, READ_TIMEOUT_MS);
    }

    public ComposeResult compose(ComposeRequest request, int readTimeoutMs) {
        JsonNode root = post(COMPOSE_PATH, request, readTimeoutMs);
        List<ComposedSource> sources = new ArrayList<>();
        JsonNode list = root.get("sources");
        if (list != null && list.isArray()) {
            for (JsonNode item : list) {
                sources.add(new ComposedSource(
                        item.path("reference").asText(""),
                        item.path("title").asText(""),
                        item.path("snippet").asText(""),
                        parseUuid(item.path("versionId").asText("")),
                        parseUuid(item.path("sectionId").asText("")),
                        item.path("anchor").asText(""),
                        stringList(item.get("headingPath"))));
            }
        }
        String failureReason = root.has("failureReason") && !root.get("failureReason").isNull()
                ? root.get("failureReason").asText() : null;
        return new ComposeResult(
                root.path("evidenceSufficiency").asText("INSUFFICIENT"),
                root.path("content").asText(""),
                sources,
                root.path("modelId").asText(""),
                root.path("promptVersion").asText(""),
                failureReason);
    }

    private JsonNode post(String path, Object payload, int readTimeoutMs) {
        int boundedReadTimeout = Math.max(MIN_READ_TIMEOUT_MS, Math.min(READ_TIMEOUT_MS, readTimeoutMs));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(CONNECT_TIMEOUT_MS, boundedReadTimeout));
        factory.setReadTimeout(boundedReadTimeout);
        RestClient client = RestClient.builder().baseUrl(runtimeUrl).requestFactory(factory).build();

        byte[] body = json.writeValueAsBytes(payload);
        Map<String, String> headers = signer.sign("POST", path, body);
        try {
            byte[] response = client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> h.setAll(headers))
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            if (response == null || response.length == 0) {
                throw new SandboxRuntimeException("SANDBOX_MODEL_UNAVAILABLE", "沙盒模型未返回响应");
            }
            JsonNode root = json.readTree(response);
            if (root == null || !root.isObject()) {
                throw new SandboxRuntimeException("INVALID_MODEL_OUTPUT", "沙盒返回格式非法");
            }
            return root;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            String code = switch (status) {
                case 401 -> "SANDBOX_AUTH_FAILED";
                case 403 -> "FORBIDDEN";
                case 422 -> "SANDBOX_REQUEST_INVALID";
                case 502 -> "INVALID_MODEL_OUTPUT";
                default -> "SANDBOX_MODEL_UNAVAILABLE";
            };
            log.warn("沙盒调用 Runtime HTTP 失败 path={} status={} code={}", path, status, code, ex);
            throw new SandboxRuntimeException(code, "沙盒模型调用失败（HTTP " + status + "）", ex);
        } catch (SandboxRuntimeException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("沙盒调用 Runtime 异常 path={} errorType={}", path, ex.getClass().getSimpleName(), ex);
            throw new SandboxRuntimeException("SANDBOX_MODEL_UNAVAILABLE", "沙盒模型调用超时或不可用", ex);
        }
    }

    private static List<String> stringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual()) {
                values.add(item.asText());
            }
        }
        return values;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public record CategoryPayload(String category, int pageCount, List<String> sampleTitles) { }

    public record CatalogPagePayload(UUID pageId, String title, String pageType, String category,
                                     String summary, List<String> aliases, List<String> headings,
                                     UUID supersededByPageId) { }

    public record NavigateRequest(String stage, String question, List<CategoryPayload> categories,
                                  List<CatalogPagePayload> catalog, String audience) {
        public NavigateRequest(String stage, String question, List<CategoryPayload> categories,
                               List<CatalogPagePayload> catalog) {
            this(stage, question, categories, catalog, null);
        }
    }

    public record NavigateResult(String stage, String matchStatus, List<String> selectedCategories,
                                 List<UUID> selectedPageIds, String reason,
                                 String modelId, String promptVersion) { }

    public record SectionPayload(UUID sectionId, UUID versionId, UUID articleId, String anchor,
                                 String heading, List<String> headingPath, String content) { }

    public record LinkedHintPayload(String relation, UUID targetPageId, String targetTitle, String summary) { }

    public record ReadPagePayload(UUID pageId, UUID versionId, String title, String category,
                                  List<SectionPayload> sections, List<LinkedHintPayload> linkedHints) { }

    public record ComposeRequest(String question, List<ReadPagePayload> pages) { }

    public record ComposedSource(String reference, String title, String snippet, UUID versionId,
                                 UUID sectionId, String anchor, List<String> headingPath) { }

    public record ComposeResult(String evidenceSufficiency, String content, List<ComposedSource> sources,
                                String modelId, String promptVersion, String failureReason) { }

    public static class SandboxRuntimeException extends RuntimeException {
        private final String errorCode;

        public SandboxRuntimeException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public SandboxRuntimeException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }
}
