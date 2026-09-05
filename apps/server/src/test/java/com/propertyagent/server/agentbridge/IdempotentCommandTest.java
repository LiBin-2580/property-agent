package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.IdempotentCommand;
import com.propertyagent.server.agentbridge.application.IdempotencyStateException;
import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
import com.propertyagent.server.shared.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * IdempotentCommand 单元测试：原子 claim 三态、过期重用、异常清理。
 */
class IdempotentCommandTest {

    private final AgentIdempotencyMapper mapper = mock(AgentIdempotencyMapper.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private IdempotentCommand command;
    private final UUID tenantId = UUID.randomUUID();
    private final String key = "test-key-1";

    @BeforeEach
    void setUp() {
        command = new IdempotentCommand(mapper, objectMapper);
    }

    @Test
    void completedSameHash_replays() throws Exception {
        String requestHash = "hash-abc";
        String responseJson = objectMapper.writeValueAsString(Map.of("ok", true));

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(0);
        when(mapper.findListByKey(anyString(), eq(key))).thenReturn(List.of(
                Map.of("status", "COMPLETED", "request_hash", requestHash, "response", responseJson)));

        Object result = command.execute(tenantId, key, requestHash, () -> Map.of("ok", false));

        assertNotNull(result);
        assertTrue(((Map<?, ?>) result).get("ok").equals(true),
                "应重放存储的响应，不执行 action");
        verify(mapper, never()).complete(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void completedDifferentHash_conflicts() {
        String requestHash = "hash-abc";

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(0);
        when(mapper.findListByKey(anyString(), eq(key))).thenReturn(List.of(
                Map.of("status", "COMPLETED", "request_hash", "different-hash", "response", "{}")));

        assertThrows(BusinessException.class, () ->
                command.execute(tenantId, key, requestHash, () -> Map.of("ok", true)));
    }

    @Test
    void runningKey_returnsTaskInProgress() {
        String requestHash = "hash-abc";

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(0);
        when(mapper.findListByKey(anyString(), eq(key))).thenReturn(List.of(
                Map.of("status", "RUNNING", "request_hash", requestHash)));

        assertThrows(BusinessException.class, () ->
                command.execute(tenantId, key, requestHash, () -> Map.of("ok", true)));
    }

    @Test
    void expiredRunning_canReclaim() throws Exception {
        String requestHash = "hash-abc";
        String responseJson = objectMapper.writeValueAsString(Map.of("reclaimed", true));

        // 第一次 claim 成功（过期记录被重写）
        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(1);
        when(mapper.complete(anyString(), anyString(), anyString(), anyString())).thenReturn(1);

        Object result = command.execute(tenantId, key, requestHash, () -> Map.of("reclaimed", true));

        assertNotNull(result);
        verify(mapper).atomicClaim(anyString(), eq(key), eq(requestHash));
        verify(mapper).complete(anyString(), eq(key), eq(requestHash), anyString());
    }

    @Test
    void expiredCompleted_canReclaim() throws Exception {
        String requestHash = "hash-abc";

        // 过期 COMPLETED 记录被 claim
        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(1);
        when(mapper.complete(anyString(), anyString(), anyString(), anyString())).thenReturn(1);

        Object result = command.execute(tenantId, key, requestHash, () -> Map.of("new", true));

        assertNotNull(result);
        verify(mapper).complete(anyString(), eq(key), eq(requestHash), anyString());
    }

    @Test
    void businessFailure_removesClaim() {
        String requestHash = "hash-abc";

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(1);

        assertThrows(BusinessException.class, () ->
                command.execute(tenantId, key, requestHash, () -> {
                    throw new BusinessException("TEST", null, "test");
                }));

        verify(mapper).deleteRunningIfMatch(anyString(), eq(key), eq(requestHash));
    }

    @Test
    void systemFailure_removesClaim() {
        String requestHash = "hash-abc";

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(1);

        assertThrows(RuntimeException.class, () ->
                command.execute(tenantId, key, requestHash, () -> {
                    throw new RuntimeException("system error");
                }));

        verify(mapper).deleteRunningIfMatch(anyString(), eq(key), eq(requestHash));
    }

    @Test
    void corruptedResponse_failsExplicitly() {
        String requestHash = "hash-abc";

        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(0);
        when(mapper.findListByKey(anyString(), eq(key))).thenReturn(List.of(
                Map.of("status", "COMPLETED", "request_hash", requestHash,
                        "response", "not-valid-json{{{" )));

        assertThrows(IdempotencyStateException.class, () ->
                command.execute(tenantId, key, requestHash, () -> Map.of("ok", true)));
    }

    @Test
    void concurrentClaim_hasBoundedRetry() {
        String requestHash = "hash-abc";

        // claim 返回 0，且 findListByKey 总是空（模拟记录消失）- 超过3次应失败
        when(mapper.atomicClaim(anyString(), eq(key), eq(requestHash))).thenReturn(0);
        when(mapper.findListByKey(anyString(), eq(key))).thenReturn(List.of());

        assertThrows(IdempotencyStateException.class, () ->
                command.execute(tenantId, key, requestHash, () -> Map.of("ok", true)));

        // 应重试3次 claim
        verify(mapper, times(4)).atomicClaim(anyString(), eq(key), eq(requestHash));
    }
}
