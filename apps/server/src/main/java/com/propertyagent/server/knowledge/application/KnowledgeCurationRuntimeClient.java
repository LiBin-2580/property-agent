package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.ServiceAuthSigner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Java → Runtime 策展分块调用（serviceAuth，独立 60 秒 HTTP 预算）。
 *
 * <p>只发送结构化输入并读取 {@code knowledge-wiki-draft-v1} JSON；任何
 * 网络/签名/模型错误都转为带稳定 errorCode 的 {@link KnowledgeCurationException}，
 * 由 Worker 将整作业置 FAILED，绝不落孤儿草稿。</p>
 */
@Component
public class KnowledgeCurationRuntimeClient {

    static final String PATH = "/internal/runtime/knowledge/curate-chunk";
    private static final int CONNECT_TIMEOUT_MS = 3_000;
    /** Runtime 单次 HTTP 上限 60s；Java 侧留 5s 传输余量。 */
    private static final int READ_TIMEOUT_MS = 65_000;

    private final RestClient restClient;
    private final ServiceAuthSigner signer;
    private final ObjectMapper json;

    public KnowledgeCurationRuntimeClient(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String runtimeUrl,
            ServiceAuthSigner signer,
            ObjectMapper json) {
        this.signer = signer;
        this.json = json;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        this.restClient = RestClient.builder().baseUrl(runtimeUrl).requestFactory(factory).build();
    }

    public CurateChunkResponse curateChunk(CurateChunkRequest request) {
        byte[] body = json.writeValueAsBytes(request);
        Map<String, String> headers = signer.sign("POST", PATH, body);
        try {
            byte[] response = restClient.post()
                    .uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> h.setAll(headers))
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            if (response == null || response.length == 0) {
                throw new KnowledgeCurationException("CURATION_MODEL_UNAVAILABLE");
            }
            JsonNode root;
            try {
                root = json.readTree(response);
            } catch (RuntimeException invalidJson) {
                throw new KnowledgeCurationException("INVALID_MODEL_OUTPUT");
            }
            if (root == null || !root.isObject()) {
                throw new KnowledgeCurationException("INVALID_MODEL_OUTPUT");
            }
            String modelId = root.path("modelId").asText("");
            String promptVersion = root.path("promptVersion").asText("");
            return new CurateChunkResponse(modelId, promptVersion, root);
        } catch (RestClientResponseException failure) {
            throw new KnowledgeCurationException(errorCode(failure.getStatusCode().value()));
        } catch (KnowledgeCurationException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new KnowledgeCurationException("CURATION_MODEL_UNAVAILABLE");
        }
    }

    private static String errorCode(int status) {
        return switch (status) {
            case 401 -> "CURATION_AUTH_FAILED";
            case 403 -> "FORBIDDEN";
            case 422 -> "CURATION_REQUEST_INVALID";
            case 502 -> "INVALID_MODEL_OUTPUT";
            default -> "CURATION_MODEL_UNAVAILABLE";
        };
    }

    /** 契约 KnowledgeCurateChunkRequest（camelCase 与 Python 端点一致）。 */
    public record CurateChunkRequest(UUID jobId, String jobType, int chunkIndex, int totalChunks,
                                     String chunkText, List<WikiIndexPagePayload> wikiIndex,
                                     List<String> existingJobSlugs) {
    }

    /** 契约 WikiIndexPageItem。 */
    public record WikiIndexPagePayload(UUID pageId, String title, String pageType, String category,
                                       String summary, List<String> aliases, List<String> headings,
                                       UUID supersededByPageId) {
    }

    /** 原始 JSON 交给 Worker 做 Java 侧严格解析。 */
    public record CurateChunkResponse(String modelId, String promptVersion, JsonNode root) {
    }

    /** 策展模型调用失败；{@code errorCode} 写入作业 error_code。 */
    public static class KnowledgeCurationException extends RuntimeException {
        private final String errorCode;

        public KnowledgeCurationException(String errorCode) {
            super(errorCode);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }
}
