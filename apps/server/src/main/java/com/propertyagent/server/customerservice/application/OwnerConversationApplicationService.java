package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.customerservice.dto.ConversationResponseAssembler;
import com.propertyagent.server.customerservice.dto.OwnerConversationCreateRequest;
import com.propertyagent.server.customerservice.dto.OwnerConversationPage;
import com.propertyagent.server.customerservice.dto.OwnerConversationResponse;
import com.propertyagent.server.customerservice.dto.OwnerMessageCreateRequest;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 业主对话应用服务（P004-M3-2 步骤 4，业主端 4 个操作）。
 *
 * <p>业主身份取 {@link TenantContext#current()} 的 operatorId（业主登录时
 * 即 OwnerAccountPrincipal.accountId，P003-M2-4）；归属校验口径（假设 3）：
 * getOwnerConversation 非本人 403（契约明确）、其余非本人 404 不泄露。
 * 消息发送委托 {@link MessageSendService}（幂等 + 状态驱动 + 乐观锁）。</p>
 */
@Service
public class OwnerConversationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(OwnerConversationApplicationService.class);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final OwnerUnitQueryService ownerUnitQueryService;
    private final OwnerAccountQueryService ownerAccountQueryService;
    private final MessageSendService messageSendService;

    public OwnerConversationApplicationService(ConversationRepository conversationRepository,
                                               MessageRepository messageRepository,
                                               OwnerUnitQueryService ownerUnitQueryService,
                                               OwnerAccountQueryService ownerAccountQueryService,
                                               MessageSendService messageSendService) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.ownerUnitQueryService = ownerUnitQueryService;
        this.ownerAccountQueryService = ownerAccountQueryService;
        this.messageSendService = messageSendService;
    }

    /** POST /owner/conversations：创建对话（带首条消息）。 */
    @Transactional
    public OwnerConversationResponse createOwnerConversation(OwnerConversationCreateRequest request) {
        TenantContext ctx = requireOwnerContext();
        UUID ownerAccountId = ctx.operatorId();

        if (request.unitId() != null) {
            boolean bound = ownerUnitQueryService.listBoundUnits(ctx.tenantId(), ownerAccountId).stream()
                    .anyMatch(b -> b.unitId().equals(request.unitId()));
            if (!bound) {
                log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                        ownerAccountId, "property_unit", request.unitId(), "createOwnerConversation");
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "房屋不存在或未绑定");
            }
        }

        Instant now = Instant.now();
        Conversation conversation = new Conversation();
        conversation.setId(UUID.randomUUID());
        conversation.setTenantId(ctx.tenantId());
        conversation.setCommunityId(ctx.communityId());
        conversation.setOwnerAccountId(ownerAccountId);
        conversation.setUnitId(request.unitId());
        conversation.setStatus(Conversation.STATUS_OPEN);
        conversation.setControlState(Conversation.CONTROL_AGENT_ACTIVE);
        conversation.setSource(Conversation.SOURCE_OWNER);
        conversation.setVersion(0L);
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        conversationRepository.insert(conversation);

        // 首条消息：直接创建 Message（不走 send() 幂等逻辑，因为 createOwnerConversation 无幂等键）
        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setTenantId(ctx.tenantId());
        message.setCommunityId(ctx.communityId());
        message.setConversationId(conversation.getId());
        message.setSenderType(Message.SENDER_OWNER);
        message.setSenderId(ownerAccountId);
        message.setSenderName(ownerName(ctx.tenantId(), ownerAccountId));
        message.setChannel("OWNER_WEB");
        message.setContent(request.content());
        message.setAttachmentIds(null);
        message.setRelatedObjectIds(null);
        message.setCreatedAt(now);
        messageRepository.insert(message);

        // 发布事件（channel=OWNER_WEB 时不触发 Agent Run，但需调用统一方法）
        messageSendService.publishMessageSentAndSetProcessing(ctx, conversation, message, "OWNER_WEB");

        return ConversationResponseAssembler.owner(conversation, List.of(message));
    }

    /** POST /owner/conversations/{id}/messages：业主发消息（幂等，状态回 OPEN）。 */
    @Transactional
    public MessageSendService.SendResult createOwnerMessage(UUID conversationId,
                                                            OwnerMessageCreateRequest request,
                                                            String idempotencyKey) {
        TenantContext ctx = requireOwnerContext();
        UUID ownerAccountId = ctx.operatorId();
        Conversation conversation = findOwned(ctx.tenantId(), conversationId, ownerAccountId);
        return messageSendService.send(ctx, conversation, Message.SENDER_OWNER, ownerAccountId,
                ownerName(ctx.tenantId(), ownerAccountId), "OWNER_WEB", request.content(),
                Conversation.STATUS_OPEN, idempotencyKey);
    }

    /** GET /owner/conversations：本人对话分页（最近消息倒序，假设 5）。 */
    @Transactional(readOnly = true)
    public OwnerConversationPage listOwnerConversations(long offset, int limit) {
        TenantContext ctx = requireOwnerContext();
        UUID ownerAccountId = ctx.operatorId();
        long total = conversationRepository.countByOwner(ctx.tenantId(), ownerAccountId);
        List<OwnerConversationResponse> items = conversationRepository
                .pageByOwner(ctx.tenantId(), ownerAccountId, offset, limit).stream()
                .map(c -> ConversationResponseAssembler.owner(c,
                        messageRepository.listByConversation(ctx.tenantId(), c.getId())))
                .toList();
        return new OwnerConversationPage(offset, limit, total, items);
    }

    /** GET /owner/conversations/{id}：本人对话详情（非本人 403，契约明确；会清除未读标记，故非 readOnly）。 */
    @Transactional
    public OwnerConversationResponse getOwnerConversation(UUID conversationId) {
        TenantContext ctx = requireOwnerContext();
        UUID ownerAccountId = ctx.operatorId();
        Conversation conversation = conversationRepository.findById(ctx.tenantId(), conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ownerAccountId, "conversation", conversationId, "getOwnerConversation");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        if (!ownerAccountId.equals(conversation.getOwnerAccountId())) {
            log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                    ownerAccountId, "conversation", conversationId, "getOwnerConversation");
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权访问该对话");
        }
        if (conversation.isHasUnreadForOwner()) {
            conversationRepository.markAsRead(ctx.tenantId(), conversationId, conversation.getVersion());
        }
        return ConversationResponseAssembler.owner(conversation,
                messageRepository.listByConversation(ctx.tenantId(), conversationId));
    }

    /** 归属校验（非本人 404 不泄露，假设 3）。 */
    private Conversation findOwned(UUID tenantId, UUID conversationId, UUID ownerAccountId) {
        Conversation conversation = conversationRepository.findById(tenantId, conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ownerAccountId, "conversation", conversationId, "createOwnerMessage");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        if (!ownerAccountId.equals(conversation.getOwnerAccountId())) {
            log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                    ownerAccountId, "conversation", conversationId, "createOwnerMessage");
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
        }
        return conversation;
    }

    private TenantContext requireOwnerContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null || ctx.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    /** 业主姓名来源：findBriefs.contactName（identity 只读 JOIN owner_contact），缺名兜底空串。 */
    private String ownerName(UUID tenantId, UUID ownerAccountId) {
        OwnerAccountBrief brief = ownerAccountQueryService.findBriefs(tenantId, List.of(ownerAccountId))
                .get(ownerAccountId);
        if (brief == null || brief.contactName() == null) {
            return "";
        }
        return brief.contactName();
    }
}