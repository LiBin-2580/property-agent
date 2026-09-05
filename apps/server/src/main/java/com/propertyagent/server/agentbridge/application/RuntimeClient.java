package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.shared.ServiceAuthSigner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;
import java.util.UUID;

/**
 * Java → Runtime 的 HTTP 客户端（签名 + 超时 + 错误分类）。
 *
 * <p>submitAgentRun/getAgentRun/resumeAgentRun 三方法；
 * 连接+响应总时限 5 秒（ExecPlan §6 P006-M4-1b 步骤 1）；
 * 错误分类：{@link RuntimeUnavailableException}（瞬时，Dispatcher 退避）、
 * {@link RuntimeBusinessException}（业务，Dispatcher 置 FAILED）。</p>
 */
@Component
public class RuntimeClient {

    private static final Logger log = LoggerFactory.getLogger(RuntimeClient.class);

    private static final String SUBMIT_PATH = "/internal/runtime/runs";
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 3000;

    private final RestClient restClient;
    private final ServiceAuthSigner signer;

    public RuntimeClient(
            @Value("${agent-runtime.url:http://127.0.0.1:8081}") String runtimeUrl,
            ServiceAuthSigner signer) {
        this.signer = signer;

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        requestFactory.setReadTimeout(READ_TIMEOUT_MS);

        this.restClient = RestClient.builder()
                .baseUrl(runtimeUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * 获取 RestClient（供 MockRestServiceServer 绑定）。
     */
    public RestClient getRestClient() {
        return restClient;
    }

    /**
     * 提交 Agent Run（幂等，重复 agent_run_id 返回同一 Run）。
     *
     * @param run AgentRun DO
     * @return AgentRunResponse（id/agentRunId/status/createdAt 等）
     * @throws RuntimeUnavailableException 瞬时错误（连接/超时/5xx/429）
     * @throws RuntimeBusinessException    业务错误（401/403/409/422）
     */
    public AgentRunResponse submitAgentRun(AgentRun run) {
        String path = SUBMIT_PATH;
        // payload 在 agent_run 表为 JSON 字符串，需解析为 Map 提交（Runtime 契约 payload: dict）
        Map<String, Object> payload = parsePayload(run.getPayload());
        Map<String, Object> body = Map.of(
                "agentRunId", run.getAgentRunId().toString(),
                "agentType", run.getAgentType(),
                "tenantId", run.getTenantId().toString(),
                "communityId", run.getCommunityId().toString(),
                "payloadVersion", run.getPayloadVersion(),
                "payload", payload,
                "correlationId", run.getCorrelationId() != null ? run.getCorrelationId() : ""
        );

        byte[] bodyBytes = toJsonBytes(body);
        Map<String, String> authHeaders = signer.sign("POST", path, bodyBytes);

        try {
            return restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        h.setAll(authHeaders);
                        h.set("X-Agent-Run-Id", run.getAgentRunId().toString());
                        h.set("Idempotency-Key", run.getAgentRunId().toString());
                    })
                    .body(bodyBytes)
                    .retrieve()
                    .body(AgentRunResponse.class);
        } catch (RestClientResponseException ex) {
            throw classifyError(ex, "submitAgentRun", run.getAgentRunId());
        } catch (Exception ex) {
            log.warn("runtime_unavailable operation=submitAgentRun agentRunId={} error={}",
                    run.getAgentRunId(), ex.getMessage());
            throw new RuntimeUnavailableException("submitAgentRun failed: " + ex.getMessage(), ex);
        }
    }

    /**
     * 查询 Agent Run 状态（只读）。
     *
     * @param agentRunId Agent Run ID
     * @return AgentRunResponse
     * @throws RuntimeUnavailableException 瞬时错误
     * @throws RuntimeBusinessException    业务错误
     */
    public AgentRunResponse getAgentRun(UUID agentRunId) {
        String path = SUBMIT_PATH + "/" + agentRunId;
        Map<String, String> authHeaders = signer.sign("GET", path, null);

        try {
            return restClient.get()
                    .uri(path)
                    .headers(h -> h.setAll(authHeaders))
                    .retrieve()
                    .body(AgentRunResponse.class);
        } catch (RestClientResponseException ex) {
            throw classifyError(ex, "getAgentRun", agentRunId);
        } catch (Exception ex) {
            log.warn("runtime_unavailable operation=getAgentRun agentRunId={} error={}",
                    agentRunId, ex.getMessage());
            throw new RuntimeUnavailableException("getAgentRun failed: " + ex.getMessage(), ex);
        }
    }

    /**
     * 恢复 Agent Run（L2 审批完成后调用）。
     *
     * @param runId   Agent Run ID
     * @param request 恢复请求（approvedRequestId/actionType/targetId/targetVersion）
     * @throws RuntimeUnavailableException 瞬时错误
     * @throws RuntimeBusinessException    业务错误
     */
    public void resumeAgentRun(UUID runId, AgentRunResumeRequest request) {
        String path = SUBMIT_PATH + "/" + runId + "/resume";
        byte[] bodyBytes = toJsonBytes(request);
        Map<String, String> authHeaders = signer.sign("POST", path, bodyBytes);

        try {
            restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        h.setAll(authHeaders);
                        h.set("X-Agent-Run-Id", runId.toString());
                        h.set("Idempotency-Key", runId.toString());
                    })
                    .body(bodyBytes)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw classifyError(ex, "resumeAgentRun", runId);
        } catch (Exception ex) {
            log.warn("runtime_unavailable operation=resumeAgentRun runId={} error={}",
                    runId, ex.getMessage());
            throw new RuntimeUnavailableException("resumeAgentRun failed: " + ex.getMessage(), ex);
        }
    }

    private RuntimeException classifyError(RestClientResponseException ex, String operation, UUID runId) {
        int status = ex.getStatusCode().value();
        String body = ex.getResponseBodyAsString();

        if (status == 401 || status == 403 || status == 409 || status == 422) {
            log.warn("runtime_business_error operation={} agentRunId={} status={} body={}",
                    operation, runId, status, body);
            return new RuntimeBusinessException(status, body);
        }

        // 5xx / 429 / 其他非 2xx → 瞬时
        log.warn("runtime_unavailable operation={} agentRunId={} status={} body={}",
                operation, runId, status, body);
        return new RuntimeUnavailableException(operation + " failed with status " + status);
    }

    private static byte[] toJsonBytes(Object obj) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            return mapper.writeValueAsBytes(obj);
        } catch (Exception ex) {
            throw new RuntimeException("JSON 序列化失败", ex);
        }
    }

    /**
     * 解析 agent_run.payload（JSON 字符串）为 Map，供 Runtime 契约 payload: dict 提交。
     * 解析失败按业务错误处理（Dispatcher 置 FAILED + 登记 failed_task，不静默丢载荷）。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parsePayload(String payloadJson) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            Object parsed = mapper.readValue(payloadJson, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
            throw new RuntimeException("payload 不是 JSON 对象");
        } catch (Exception ex) {
            log.warn("runtime_payload_parse_error payloadJson={}", payloadJson);
            throw new RuntimeBusinessException(422, "AgentRun payload 解析失败: " + ex.getMessage());
        }
    }

    /**
     * Agent Run 响应（契约 AgentRunResponse）。
     */
    public record AgentRunResponse(
            UUID id,
            UUID agentRunId,
            String agentType,
            String status,
            String waitingFor,
            String currentSubgraph,
            String createdAt,
            String updatedAt
    ) {
    }

    /**
     * Agent Run 恢复请求（契约 AgentRunResumeRequest）。
     */
    public record AgentRunResumeRequest(
            UUID approvedRequestId,
            String actionType,
            UUID targetId,
            Long targetVersion
    ) {
    }
}
