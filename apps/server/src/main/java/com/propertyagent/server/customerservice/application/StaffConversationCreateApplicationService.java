package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.ConversationControlEvent;
import com.propertyagent.server.customerservice.domain.IdempotencyRecord;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.customerservice.dto.ConversationDetailResponse;
import com.propertyagent.server.customerservice.dto.ConversationResponseAssembler;
import com.propertyagent.server.customerservice.dto.StaffConversationCreateRequest;
import com.propertyagent.server.customerservice.repository.ConversationControlEventRepository;
import com.propertyagent.server.customerservice.repository.ConversationIdempotencyMapper;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.identity.api.StaffConversationOwnerEligibilityPort;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.property.api.StaffConversationPropertyEligibilityPort;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 员工新建会话事务：资格锁、业务初始事实、脱敏审计与响应快照原子提交。 */
@Service
public class StaffConversationCreateApplicationService {

    private static final Logger log = LoggerFactory.getLogger(StaffConversationCreateApplicationService.class);
    private static final String INITIALIZATION_REASON = "STAFF_CONVERSATION_INIT";
    private static final Set<String> ALLOWED_ROLES = Set.of("ROLE-001", "ROLE-002");
    private static final int CLAIM_ATTEMPTS = 3;

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final ConversationControlEventRepository controlEventRepository;
    private final ConversationIdempotencyMapper idempotencyMapper;
    private final StaffConversationIdempotencyCodec idempotencyCodec;
    private final CurrentActorService currentActorService;
    private final StaffConversationOwnerEligibilityPort ownerEligibilityPort;
    private final StaffConversationPropertyEligibilityPort propertyEligibilityPort;
    private final OwnerAccountQueryService ownerAccountQueryService;
    private final ConversationUnitQueryService unitQueryService;
    private final AuditEventService auditEventService;
    private final ObjectMapper objectMapper;

    public StaffConversationCreateApplicationService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            ConversationControlEventRepository controlEventRepository,
            ConversationIdempotencyMapper idempotencyMapper,
            StaffConversationIdempotencyCodec idempotencyCodec,
            CurrentActorService currentActorService,
            StaffConversationOwnerEligibilityPort ownerEligibilityPort,
            StaffConversationPropertyEligibilityPort propertyEligibilityPort,
            OwnerAccountQueryService ownerAccountQueryService,
            ConversationUnitQueryService unitQueryService,
            AuditEventService auditEventService,
            ObjectMapper objectMapper) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.controlEventRepository = controlEventRepository;
        this.idempotencyMapper = idempotencyMapper;
        this.idempotencyCodec = idempotencyCodec;
        this.currentActorService = currentActorService;
        this.ownerEligibilityPort = ownerEligibilityPort;
        this.propertyEligibilityPort = propertyEligibilityPort;
        this.ownerAccountQueryService = ownerAccountQueryService;
        this.unitQueryService = unitQueryService;
        this.auditEventService = auditEventService;
        this.objectMapper = objectMapper;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreateResult create(StaffConversationCreateRequest request, String rawIdempotencyKey) {
        TenantContext context = requireContext();
        CurrentActorService.InternalActor actor = requireActor(context);
        String physicalKey = idempotencyCodec.physicalKey(context.tenantId(), context.communityId(),
                actor.accountId(), rawIdempotencyKey);
        String requestHash = idempotencyCodec.requestHash(request.ownerAccountId(), request.unitId(),
                request.channel(), request.content());

        ClaimResult claim = claimOrReplay(context, actor, physicalKey, requestHash);
        if (claim.replay() != null) {
            return new CreateResult(claim.replay(), true);
        }

        if (!ownerEligibilityPort.lockActiveOwner(context.tenantId(), context.communityId(),
                request.ownerAccountId())) {
            throw notFound();
        }
        if (request.unitId() != null && !propertyEligibilityPort.lockCurrentOwnerBinding(
                context.tenantId(), context.communityId(), request.ownerAccountId(), request.unitId())) {
            throw notFound();
        }

        Instant now = idempotencyMapper.selectDatabaseStatementTime();
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        Conversation conversation = new Conversation();
        conversation.setId(conversationId);
        conversation.setTenantId(context.tenantId());
        conversation.setCommunityId(context.communityId());
        conversation.setOwnerAccountId(request.ownerAccountId());
        conversation.setUnitId(request.unitId());
        conversation.setStatus(Conversation.STATUS_WAITING_STAFF);
        conversation.setControlState(Conversation.CONTROL_HUMAN_TAKEOVER);
        conversation.setProcessingState(Conversation.PROCESSING_STATE_WAITING_HUMAN);
        conversation.setHasUnreadForOwner(false);
        conversation.setSource(Conversation.SOURCE_STAFF);
        conversation.setVersion(0L);
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        conversationRepository.insert(conversation);

        Message message = new Message();
        message.setId(messageId);
        message.setTenantId(context.tenantId());
        message.setCommunityId(context.communityId());
        message.setConversationId(conversationId);
        message.setSenderType(Message.SENDER_STAFF);
        message.setSenderId(actor.accountId());
        message.setSenderName(actor.displayName() == null ? "" : actor.displayName());
        message.setChannel(request.channel());
        message.setContent(request.content());
        message.setAttachmentIds(null);
        message.setRelatedObjectIds(null);
        message.setReplyKind(null);
        message.setFollowUpQuestions(null);
        message.setSources(null);
        message.setCreatedAt(now);
        messageRepository.insert(message);

        ConversationControlEvent controlEvent = new ConversationControlEvent();
        controlEvent.setId(UUID.randomUUID());
        controlEvent.setTenantId(context.tenantId());
        controlEvent.setCommunityId(context.communityId());
        controlEvent.setConversationId(conversationId);
        controlEvent.setStateFrom(Conversation.CONTROL_HUMAN_TAKEOVER);
        controlEvent.setStateTo(Conversation.CONTROL_HUMAN_TAKEOVER);
        controlEvent.setOperatorId(actor.accountId());
        controlEvent.setReason(INITIALIZATION_REASON);
        controlEvent.setOccurredAt(now);
        controlEventRepository.insert(controlEvent);

        Map<String, Object> auditContext = request.unitId() == null
                ? Map.of("ownerAccountId", request.ownerAccountId(), "channel", request.channel(),
                "messageId", messageId)
                : Map.of("ownerAccountId", request.ownerAccountId(), "unitId", request.unitId(),
                "channel", request.channel(), "messageId", messageId);
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), context.tenantId(), context.communityId(), now,
                AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                actor.accountId(), actor.displayName(), request.ownerAccountId(),
                "STAFF_CONVERSATION_CREATED", null, "conversation", conversationId,
                null, null, AuditEventService.RESULT_SUCCESS, INITIALIZATION_REASON, null, auditContext));

        ConversationDetailResponse response = assembleResponse(conversation, message, request.ownerAccountId(),
                request.unitId());
        StaffConversationEnvelope envelope = new StaffConversationEnvelope(1,
                StaffConversationIdempotencyCodec.OPERATION_ID, context.communityId(), actor.accountId(),
                conversationId, response);
        if (idempotencyMapper.completeStaffConversationClaim(context.tenantId(), physicalKey, requestHash,
                writeEnvelope(envelope)) != 1) {
            throw taskInProgress();
        }
        return new CreateResult(response, false);
    }

    private ClaimResult claimOrReplay(TenantContext context, CurrentActorService.InternalActor actor,
                                      String physicalKey, String requestHash) {
        for (int attempt = 0; attempt < CLAIM_ATTEMPTS; attempt++) {
            if (idempotencyMapper.claimOrReclaimStaffConversation(
                    context.tenantId(), physicalKey, requestHash) == 1) {
                return new ClaimResult(null);
            }

            IdempotencyRecord existing = idempotencyMapper.lockStaffConversationClaim(
                    context.tenantId(), physicalKey);
            if (existing == null) {
                // A concurrent retention worker may have deleted the expired row after ON CONFLICT.
                continue;
            }
            Instant databaseNow = idempotencyMapper.selectDatabaseStatementTime();
            if (existing.getExpiresAt() == null || !existing.getExpiresAt().isAfter(databaseNow)) {
                if (idempotencyMapper.reclaimStaffConversationClaim(context.tenantId(), physicalKey,
                        requestHash) == 1) {
                    return new ClaimResult(null);
                }
                continue;
            }
            if (!requestHash.equals(existing.getRequestHash())) {
                throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                        "相同幂等键对应了不同请求");
            }
            if (IdempotencyRecord.STATUS_RUNNING.equals(existing.getStatus())) {
                throw taskInProgress();
            }
            if (!IdempotencyRecord.STATUS_COMPLETED.equals(existing.getStatus())) {
                throw taskInProgress();
            }
            return new ClaimResult(replaySnapshot(existing.getResponse(), context, actor));
        }
        throw taskInProgress();
    }

    private ConversationDetailResponse replaySnapshot(String json, TenantContext context,
                                                       CurrentActorService.InternalActor actor) {
        try {
            StaffConversationEnvelope envelope = objectMapper.readValue(json, StaffConversationEnvelope.class);
            if (envelope == null || envelope.schemaVersion() != 1
                    || !StaffConversationIdempotencyCodec.OPERATION_ID.equals(envelope.operationId())
                    || !context.communityId().equals(envelope.communityId())
                    || !actor.accountId().equals(envelope.actorId())
                    || envelope.conversationId() == null || envelope.response() == null
                    || !envelope.conversationId().equals(envelope.response().id())) {
                throw malformedSnapshot();
            }
            if (conversationRepository.findByIdInCommunity(context.tenantId(), context.communityId(),
                    envelope.conversationId()).isEmpty()) {
                throw notFound();
            }
            return envelope.response();
        } catch (JacksonException exception) {
            throw malformedSnapshot();
        }
    }

    private ConversationDetailResponse assembleResponse(Conversation conversation, Message message,
                                                        UUID ownerAccountId, UUID unitId) {
        OwnerAccountBrief brief = ownerAccountQueryService.findBriefs(conversation.getTenantId(),
                List.of(ownerAccountId)).get(ownerAccountId);
        String ownerName = brief == null || brief.contactName() == null ? "" : brief.contactName();
        String unitName = unitId == null ? "" : unitQueryService.findUnitNames(
                conversation.getTenantId(), List.of(unitId)).getOrDefault(unitId, "");
        return ConversationResponseAssembler.detail(conversation, ownerName, unitName,
                List.of(message), false);
    }

    private String writeEnvelope(StaffConversationEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JacksonException exception) {
            throw new IllegalStateException("客服会话响应快照序列化失败", exception);
        }
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null || context.tenantId() == null || context.communityId() == null
                || context.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return context;
    }

    private CurrentActorService.InternalActor requireActor(TenantContext context) {
        CurrentActorService.InternalActor actor = currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权创建客服会话"));
        if (!actor.accountId().equals(context.operatorId())) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前操作者与可信上下文不一致");
        }
        if (actor.roles() == null || actor.roles().stream().noneMatch(ALLOWED_ROLES::contains)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权创建客服会话");
        }
        return actor;
    }

    private BusinessException notFound() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主或房屋不存在或不可用");
    }

    private BusinessException taskInProgress() {
        return new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求正在处理中，请稍后重试");
    }

    private BusinessException malformedSnapshot() {
        log.error("客服会话幂等响应快照 envelope 无效，停止重放");
        return new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "请求暂时无法处理");
    }

    public record CreateResult(ConversationDetailResponse response, boolean replayed) { }

    public record StaffConversationEnvelope(int schemaVersion, String operationId, UUID communityId,
                                            UUID actorId, UUID conversationId,
                                            ConversationDetailResponse response) { }

    private record ClaimResult(ConversationDetailResponse replay) { }
}
