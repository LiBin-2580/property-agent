package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.MessageSentEvent;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.IdempotencyRecord;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.customerservice.dto.MessageResponse;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.IdempotencyRepository;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 对话消息发送服务（P004-M3-2 步骤 4，幂等 + 消息写入 + 状态驱动）。
 *
 * <p>复用共享表 idempotency_record（M2-3 同构，假设 4）：request_hash =
 * SHA-256(conversationId + "|" + senderType + "|" + content)；三态语义
 * （重放返回首次结果 + Idempotency-Replayed / 同 Key 异载荷 409
 * IDEMPOTENCY_CONFLICT / 处理中 409 TASK_IN_PROGRESS）。幂等记录、消息
 * 写入与状态更新同事务；状态更新乐观锁（version 冲突 409 VERSION_CONFLICT，假设 8）。</p>
 */
@Service
public class MessageSendService {

    private static final Logger log = LoggerFactory.getLogger(MessageSendService.class);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public MessageSendService(ConversationRepository conversationRepository,
                              MessageRepository messageRepository,
                              IdempotencyRepository idempotencyRepository,
                              ObjectMapper objectMapper,
                              ApplicationEventPublisher eventPublisher) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    /** 发送结果（response 供响应体；replayed 供 Controller 设置 Idempotency-Replayed 头）。 */
    public record SendResult(MessageResponse response, boolean replayed) {
    }

    /**
     * 发送消息并驱动对话状态（targetStatus 为消息后的业务状态：
     * 业主消息 → OPEN、客服消息 → WAITING_OWNER，审查建议 3）。
     * 调用方已校验对话归属；本方法幂等 + 写入同事务。
     */
    @Transactional
    public SendResult send(TenantContext ctx, Conversation conversation, String senderType,
                           UUID senderId, String senderName, String channel, String content,
                           String targetStatus, String idempotencyKey) {
        Instant now = Instant.now();
        idempotencyRepository.deleteExpired(now);

        String requestHash = hash(conversation.getId(), senderType, content);
        IdempotencyRecord existing = idempotencyRepository.findByKey(ctx.tenantId(), idempotencyKey)
                .orElse(null);
        if (existing != null) {
            return handleExisting(ctx.tenantId(), existing, requestHash);
        }
        boolean acquired = idempotencyRepository.tryInsertRunning(ctx.tenantId(), idempotencyKey,
                requestHash, now, now.plus(IDEMPOTENCY_TTL));
        if (!acquired) {
            IdempotencyRecord record = idempotencyRepository.findByKey(ctx.tenantId(), idempotencyKey)
                    .orElseThrow(() -> new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT,
                            "该请求正在处理中，请稍后重试"));
            return handleExisting(ctx.tenantId(), record, requestHash);
        }

        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setTenantId(ctx.tenantId());
        message.setCommunityId(ctx.communityId());
        message.setConversationId(conversation.getId());
        message.setSenderType(senderType);
        message.setSenderId(senderId);
        message.setSenderName(senderName);
        message.setChannel(channel);
        message.setContent(content);
        message.setAttachmentIds(null);
        message.setRelatedObjectIds(null);
        message.setCreatedAt(now);
        messageRepository.insert(message);

        conversation.setStatus(targetStatus);
        conversation.setUpdatedAt(now);
        int rows = conversationRepository.update(conversation);
        if (rows == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "对话已被并发修改，请刷新后重试");
        }

        MessageResponse response = toResponse(message);
        idempotencyRepository.complete(ctx.tenantId(), idempotencyKey, toJson(response), now);

        // 非重放成功路径：置 PROCESSING + 发布事件（M4-1a 事件驱动登记）
        publishMessageSentAndSetProcessing(ctx, conversation, message, channel);

        return new SendResult(response, false);
    }

    /**
     * 统一方法：登记条件满足时置 PROCESSING + 发布 MessageSentEvent（事件发布点唯一化）。
     *
     * <p>登记条件：channel != OWNER_WEB 且 senderType != AGENT 且 control_state != HUMAN_TAKEOVER；
     * PAUSED 检查留 TODO 至 M4-3（P006 假设 4 分阶段口径）。</p>
     */
    public void publishMessageSentAndSetProcessing(TenantContext ctx, Conversation conversation,
                                                   Message message, String channel) {
        // 登记条件判断（P006-M4-2 假设 3：Agent 消息不触发新 Run，防死循环）
        boolean shouldRegister = !"OWNER_WEB".equals(channel)
                && !"AGENT".equals(message.getSenderType())
                && !Conversation.CONTROL_HUMAN_TAKEOVER.equals(conversation.getControlState());

        // TODO: M4-3 AgentControl 接线后补 PAUSED 检查（P006 假设 4）

        if (shouldRegister) {
            conversation.setProcessingState(Conversation.PROCESSING_STATE_PROCESSING);
            conversation.setUpdatedAt(Instant.now());
            conversationRepository.update(conversation);

            MessageSentEvent event = new MessageSentEvent(
                    ctx.tenantId(),
                    ctx.communityId(),
                    conversation.getId(),
                    message.getId(),
                    message.getSenderType(),
                    channel,
                    message.getContent()
            );
            eventPublisher.publishEvent(event);
            log.debug("MessageSentEvent published: conversationId={}, messageId={}",
                    conversation.getId(), message.getId());
        }
    }

    private SendResult handleExisting(UUID tenantId, IdempotencyRecord existing, String requestHash) {
        if (IdempotencyRecord.STATUS_COMPLETED.equals(existing.getStatus())) {
            if (requestHash.equals(existing.getRequestHash())) {
                return new SendResult(fromJson(existing.getResponse()), true);
            }
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    "同一幂等键已用于不同请求，禁止重放不同载荷");
        }
        throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT,
                "该请求正在处理中，请稍后重试");
    }

    /** 请求载荷哈希：conversationId + senderType + content（假设 4）。 */
    private static String hash(UUID conversationId, String senderType, String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String payload = conversationId + "|" + senderType + "|" + content;
            byte[] bytes = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static MessageResponse toResponse(Message message) {
        return new MessageResponse(message.getId(), message.getConversationId(),
                message.getSenderType(), message.getSenderName(), message.getChannel(),
                message.getContent(), List.of(), List.of(), message.getCreatedAt());
    }

    private String toJson(MessageResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化消息响应失败", ex);
        }
    }

    private MessageResponse fromJson(String json) {
        try {
            return objectMapper.readValue(json, MessageResponse.class);
        } catch (Exception ex) {
            throw new IllegalStateException("反序列化幂等重放响应失败", ex);
        }
    }
}