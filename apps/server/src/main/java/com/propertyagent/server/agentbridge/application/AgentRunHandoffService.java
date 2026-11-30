package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Preserves trusted AgentRun identity when CUSTOMER_SERVICE hands work to COLLECTION. */
@Service
public class AgentRunHandoffService {

    private final AgentRunRepository repository;
    private final AgentRunRegistrationService registrationService;
    private final ObjectMapper objectMapper;

    public AgentRunHandoffService(AgentRunRepository repository,
                                  AgentRunRegistrationService registrationService,
                                  ObjectMapper objectMapper) {
        this.repository = repository;
        this.registrationService = registrationService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AgentRun handoffCollection(ToolContext context, UUID conversationId, UUID messageId) {
        if (!AgentRun.TYPE_CUSTOMER_SERVICE.equals(context.agentType())) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "仅客服 Agent 可交接财务追缴 Agent");
        }
        AgentRun parent = requireSourceBinding(context, conversationId, messageId);
        Map<String, Object> payload = parsePayload(parent.getPayload());
        Map<String, Object> childPayload = new HashMap<>(payload);
        childPayload.put("parentAgentRunId", parent.getAgentRunId().toString());
        return registrationService.registerAgentRun(
                context.tenantId(), context.communityId(), AgentRun.TYPE_COLLECTION,
                parent.getPayloadVersion(), childPayload,
                "handoff:" + parent.getAgentRunId() + ":COLLECTION",
                parent.getCorrelationId());
    }

    /** 在幂等 claim 前确认工具请求仍绑定当前持久化 Run 的原始消息。 */
    @Transactional(readOnly = true)
    public void assertSourceBinding(ToolContext context, UUID conversationId, UUID messageId) {
        requireSourceBinding(context, conversationId, messageId);
    }

    /** 在幂等 claim 前确认对话型工具目标绑定当前持久化 Run 的源对话。 */
    @Transactional(readOnly = true)
    public void assertConversationSourceBinding(ToolContext context, UUID conversationId) {
        if (conversationId == null) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "客服转人工必须关联源对话");
        }
        AgentRun run = requireRun(context);
        Map<String, Object> payload = parsePayload(run.getPayload());
        if (!conversationId.toString().equals(String.valueOf(payload.get("conversationId")))) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "工具请求对话与原始 Agent Run 载荷不一致");
        }
    }

    /**
     * 已验证的 Run 源消息 ID（知识缺口样本来源）。
     *
     * <p>先复核 {@code payload.conversationId} 与请求对话一致，再返回
     * {@code payload.messageId}；缺字段时按载荷不可用处理，绝不猜测。</p>
     */
    @Transactional(readOnly = true)
    public UUID sourceMessageId(ToolContext context, UUID conversationId) {
        assertConversationSourceBinding(context, conversationId);
        Map<String, Object> payload = parsePayload(requireRun(context).getPayload());
        Object messageId = payload.get("messageId");
        if (messageId == null) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "原始 Agent Run 载荷缺少源消息");
        }
        try {
            return UUID.fromString(messageId.toString());
        } catch (IllegalArgumentException failure) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "原始 Agent Run 载荷的源消息无效");
        }
    }

    /**
     * 辅助观测用：尽力读取已验证 Run 的源消息 ID；缺失或非法时返回 empty，不抛业务异常。
     *
     * <p>不加事务注解：由调用方事务内直接读取，避免校验失败的异常穿过事务代理
     * 把已完成的建单/转人工标记为 rollback-only。</p>
     */
    public java.util.Optional<UUID> findSourceMessageId(ToolContext context, UUID conversationId) {
        if (conversationId == null) {
            return java.util.Optional.empty();
        }
        Map<String, Object> payload = parsePayload(requireRun(context).getPayload());
        if (!conversationId.toString().equals(String.valueOf(payload.get("conversationId")))) {
            return java.util.Optional.empty();
        }
        Object messageId = payload.get("messageId");
        if (messageId == null) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(UUID.fromString(messageId.toString()));
        } catch (IllegalArgumentException failure) {
            return java.util.Optional.empty();
        }
    }

    /** A repair Run can request images only for the work order that created it. */
    @Transactional(readOnly = true)
    public void assertWorkOrderSourceBinding(ToolContext context, UUID workOrderId) {
        if (workOrderId == null || !AgentRun.TYPE_WORK_ORDER.equals(context.agentType())
                || !workOrderId.toString().equals(parsePayload(requireRun(context).getPayload()).get("workOrderId"))) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "工单不存在");
        }
    }

    private AgentRun requireSourceBinding(ToolContext context, UUID conversationId, UUID messageId) {
        AgentRun run = requireRun(context);
        Map<String, Object> payload = parsePayload(run.getPayload());
        if (!conversationId.toString().equals(String.valueOf(payload.get("conversationId")))
                || !messageId.toString().equals(String.valueOf(payload.get("messageId")))) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "工具请求来源与原始 Agent Run 载荷不一致");
        }
        return run;
    }

    private AgentRun requireRun(ToolContext context) {
        return repository.findByAgentRunId(context.tenantId(), context.agentRunId())
                .filter(candidate -> context.communityId().equals(candidate.getCommunityId()))
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "Agent Run 不存在"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parsePayload(String payloadJson) {
        try {
            Object parsed = objectMapper.readValue(payloadJson, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
        } catch (JacksonException ignored) {
            // Converted below to a stable business error without exposing payload details.
        }
        throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                "原始 Agent Run 载荷不可用于交接");
    }
}
