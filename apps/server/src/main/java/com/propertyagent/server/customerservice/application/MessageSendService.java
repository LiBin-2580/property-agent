package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.customerservice.api.ConversationAutomationGate;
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
import java.util.Map;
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
public class MessageSendService implements AgentMessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageSendService.class);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final ConversationAutomationGate automationGate;

    public MessageSendService(ConversationRepository conversationRepository,
                              MessageRepository messageRepository,
                              IdempotencyRepository idempotencyRepository,
                              ObjectMapper objectMapper,
                              ApplicationEventPublisher eventPublisher,
                              ConversationAutomationGate automationGate) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.automationGate = automationGate;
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

        // 27.d-S1：系统通知会话的回复与 Worker 追加 SYSTEM 消息可能并发。回复方先以
        // FOR NO KEY UPDATE 锁定会话并读取最新版本；通知方持锁期间回复等待，提交后
        // 基于新 version 写入，避免消息插入后因版本冲突整体回滚而丢失业主消息。
        // 该锁与消息外键的 KEY SHARE 兼容，不会形成 M-01 的锁顺序反转。
        if (Conversation.SOURCE_COLLECTION_REMINDER.equals(conversation.getSource())) {
            conversation = conversationRepository.lockByIdForNoKeyUpdate(ctx.tenantId(),
                            conversation.getCommunityId(), conversation.getId())
                    .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在"));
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
        if (!"OWNER".equals(senderType)) {
            conversation.setHasUnreadForOwner(true);
        }
        // 系统催缴通知会话由人工承接：业主消息进入待人工处理；客服回复后等待业主，
        // 不参与 Agent 自动化。
        if (Conversation.SOURCE_COLLECTION_REMINDER.equals(conversation.getSource())) {
            conversation.setProcessingState(Message.SENDER_OWNER.equals(senderType)
                    ? Conversation.PROCESSING_STATE_WAITING_HUMAN
                    : Conversation.PROCESSING_STATE_RESULT);
        }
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
     * Agent 回复消息写入（API 接口实现）。
     */
    @Override
    @Transactional
    public UUID sendAgentReply(UUID tenantId, UUID conversationId,
                               String content, String kind,
                               List<String> followUpQuestions,
                               List<AgentMessageService.AgentReplySource> sourceRefs,
                               String idempotencyKey) {
        // 转换 API DTO → 内部 DTO
        List<MessageResponse.AgentReplySource> sources = null;
        if (sourceRefs != null) {
            sources = sourceRefs.stream()
                    .map(s -> new MessageResponse.AgentReplySource(s.reference(), s.title(), s.snippet()))
                    .toList();
        }

        SendResult result = sendAgentReplyInternal(tenantId, conversationId, content, kind,
                followUpQuestions, sources, idempotencyKey);
        return result.response().id();
    }

    /**
     * Agent 回复消息写入（内部方法，按 conversationId 查询）。
     */
    @Transactional
    public SendResult sendAgentReplyInternal(UUID tenantId, UUID conversationId,
                                             String content, String kind,
                                             List<String> followUpQuestions,
                                             List<MessageResponse.AgentReplySource> sources,
                                             String idempotencyKey) {
        Conversation conversation = conversationRepository.findById(tenantId, conversationId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在"));
        TenantContext ctx = new TenantContext(tenantId, conversation.getCommunityId(), null);
        return sendAgentReply(ctx, conversation, content, kind, followUpQuestions, sources, idempotencyKey);
    }

    /**
     * Agent 回复消息写入（内部方法，调用方已持有 Conversation 对象）。
     *
     * <p>与 {@link #send} 的区别：
     * <ul>
     *   <li>senderType 固定为 AGENT</li>
     *   <li>持久化 kind/followUpQuestions/sources 到 message 新增字段</li>
     *   <li>conversation.status 按 kind 更新（ANSWER→WAITING_OWNER、CLARIFY→WAITING_STAFF）</li>
     *   <li>不触发 Agent Run 登记（publishMessageSentAndSetProcessing 已排除 AGENT）</li>
     * </ul>
     *
     * <p>幂等登记、消息写入、状态更新、幂等完成处于同一事务（消除重复发送窗口）。</p>
     */
    @Transactional
    public SendResult sendAgentReply(TenantContext ctx, Conversation conversation,
                                     String content, String kind,
                                     List<String> followUpQuestions,
                                     List<MessageResponse.AgentReplySource> sources,
                                     String idempotencyKey) {
        Instant now = Instant.now();
        idempotencyRepository.deleteExpired(now);

        String requestHash = hash(conversation.getId(), Message.SENDER_AGENT, content);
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

        // 与 send() 相同的系统通知会话串行化；Agent 回复本不应进入该来源，
        // 这里作为二级防御避免并发版本冲突导致消息回滚。
        if (Conversation.SOURCE_COLLECTION_REMINDER.equals(conversation.getSource())) {
            conversation = conversationRepository.lockByIdForNoKeyUpdate(ctx.tenantId(),
                            conversation.getCommunityId(), conversation.getId())
                    .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在"));
        }

        // 按 kind 决定目标状态
        String targetStatus = "ANSWER".equals(kind)
                ? Conversation.STATUS_WAITING_OWNER
                : Conversation.STATUS_WAITING_STAFF;

        // 写入消息（含 agent 回复元数据）
        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setTenantId(ctx.tenantId());
        message.setCommunityId(ctx.communityId());
        message.setConversationId(conversation.getId());
        message.setSenderType(Message.SENDER_AGENT);
        message.setSenderId(null);
        message.setSenderName("Agent");
        message.setChannel("AGENT");
        message.setContent(content);
        message.setAttachmentIds(null);
        message.setRelatedObjectIds(null);
        message.setReplyKind(kind);
        message.setFollowUpQuestions(toJson(followUpQuestions));
        message.setSources(toJson(sources));
        message.setCreatedAt(now);
        messageRepository.insert(message);

        conversation.setStatus(targetStatus);
        conversation.setUpdatedAt(now);
        conversation.setHasUnreadForOwner(true);
        int rows = conversationRepository.update(conversation);
        if (rows == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "对话已被并发修改，请刷新后重试");
        }

        MessageResponse response = toResponse(message);
        idempotencyRepository.complete(ctx.tenantId(), idempotencyKey, toJson(response), now);

        // AGENT 消息不触发 Agent Run（publishMessageSentAndSetProcessing 已排除）

        return new SendResult(response, false);
    }

    /**
     * 系统催缴通知消息写入（27.d-S1）。
     *
     * <p>senderType 固定 SYSTEM、channel 固定 OWNER_WEB，不冒充 AGENT；消息写入后
     * 会话置 WAITING_OWNER + RESULT 并标记业主未读。系统通知不发布
     * MessageSentEvent，不触发客服 Agent 自动化。幂等与消息写入同事务。</p>
     */
    @Transactional
    public UUID sendSystemNotification(UUID tenantId, UUID communityId, Conversation conversation,
                                       String content, String idempotencyKey) {
        Instant now = Instant.now();
        idempotencyRepository.deleteExpired(now);

        String requestHash = hash(conversation.getId(), Message.SENDER_SYSTEM, content);
        IdempotencyRecord existing = idempotencyRepository.findByKey(tenantId, idempotencyKey)
                .orElse(null);
        if (existing != null) {
            return handleExisting(tenantId, existing, requestHash).response().id();
        }
        boolean acquired = idempotencyRepository.tryInsertRunning(tenantId, idempotencyKey,
                requestHash, now, now.plus(IDEMPOTENCY_TTL));
        if (!acquired) {
            IdempotencyRecord record = idempotencyRepository.findByKey(tenantId, idempotencyKey)
                    .orElseThrow(() -> new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT,
                            "该请求正在处理中，请稍后重试"));
            return handleExisting(tenantId, record, requestHash).response().id();
        }

        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setTenantId(tenantId);
        message.setCommunityId(communityId);
        message.setConversationId(conversation.getId());
        message.setSenderType(Message.SENDER_SYSTEM);
        message.setSenderId(null);
        message.setSenderName("系统通知");
        message.setChannel(Message.CHANNEL_OWNER_WEB);
        message.setContent(content);
        message.setAttachmentIds(null);
        message.setRelatedObjectIds(null);
        message.setCreatedAt(now);
        messageRepository.insert(message);

        conversation.setStatus(Conversation.STATUS_WAITING_OWNER);
        conversation.setProcessingState(Conversation.PROCESSING_STATE_RESULT);
        conversation.setHasUnreadForOwner(true);
        conversation.setUpdatedAt(now);
        int rows = conversationRepository.update(conversation);
        if (rows == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "对话已被并发修改，请刷新后重试");
        }

        idempotencyRepository.complete(tenantId, idempotencyKey,
                toJson(toResponse(message)), now);
        return message.getId();
    }

    /**
     * 统一方法：登记条件满足时发布 MessageSentEvent（事件发布点唯一化）。
     *
     * <p>登记条件（M8 链路修复，方案 A 已确认 2026-09-03，对齐 Agent Spec §6.3）：
     * 发送方是业主（OWNER，任意渠道），或客服补录（STAFF 且 channel 非 OWNER_WEB）；排除
     * AGENT 消息（防死循环，P006 假设 3）；HUMAN_TAKEOVER 不登记（P006 假设 4、AC-008）；
     * 对话级 PAUSED 由 {@link ConversationAutomationGate} 端口在发布前预拦
     * （agentbridge 实现，依赖方向 agentbridge → customerservice.api，无环）。</p>
     *
     * <p>治理侧二级防御：{@link AgentRunRegistrationListener} 在监听侧再次检查
     * CONVERSATION PAUSED，并将登记与 processing_state=PROCESSING 置位原子完成
     * （agentbridge 模块，V12 口径 "processing_state 由 agentbridge 更新"）。</p>
     */
    public void publishMessageSentAndSetProcessing(TenantContext ctx, Conversation conversation,
                                                   Message message, String channel) {
        // 登记条件判断（方案 A：按发送方语义 + 客服补录渠道 + 治理门禁预拦）
        boolean ownerReached = Message.SENDER_OWNER.equals(message.getSenderType());
        boolean staffBackfill = Message.SENDER_STAFF.equals(message.getSenderType())
                && !Message.CHANNEL_OWNER_WEB.equals(channel);
        boolean collectionNotice = Conversation.SOURCE_COLLECTION_REMINDER.equals(conversation.getSource());
        boolean shouldRegister = (ownerReached || staffBackfill)
                && !Message.SENDER_AGENT.equals(message.getSenderType())
                && !collectionNotice
                && !Conversation.CONTROL_HUMAN_TAKEOVER.equals(conversation.getControlState())
                && !automationGate.isConversationPaused(ctx.tenantId(), ctx.communityId(),
                        conversation.getId());

        if (shouldRegister) {
            // 同步内存对象并落库：创建对话等直接组装响应的路径需立即反映 PROCESSING（M8 主线行为）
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
                message.getContent(), List.of(), List.of(), message.getCreatedAt(),
                message.getReplyKind(),
                parseFollowUpQuestions(message.getFollowUpQuestions()),
                parseSources(message.getSources()));
    }

    @SuppressWarnings("unchecked")
    private static List<String> parseFollowUpQuestions(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return new ObjectMapper().readValue(json, List.class);
        } catch (Exception ex) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<MessageResponse.AgentReplySource> parseSources(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Object> raw = new ObjectMapper().readValue(json, List.class);
            return raw.stream()
                    .filter(item -> item instanceof Map)
                    .map(item -> {
                        Map<String, Object> m = (Map<String, Object>) item;
                        return new MessageResponse.AgentReplySource(
                                m.get("reference") != null ? m.get("reference").toString() : null,
                                m.get("title") != null ? m.get("title").toString() : null,
                                m.get("snippet") != null ? m.get("snippet").toString() : null);
                    })
                    .toList();
        } catch (Exception ex) {
            return null;
        }
    }

    private String toJson(MessageResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化消息响应失败", ex);
        }
    }

    private <T> String toJson(List<T> list) {
        if (list == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化列表失败", ex);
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