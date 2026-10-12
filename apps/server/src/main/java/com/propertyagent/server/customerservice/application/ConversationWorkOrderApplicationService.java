package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.IdempotencyRecord;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.customerservice.dto.ConversationWorkOrderCreateRequest;
import com.propertyagent.server.customerservice.repository.ConversationIdempotencyMapper;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.StaffConversationOwnerEligibilityPort;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.property.api.StaffConversationPropertyEligibilityPort;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;
import com.propertyagent.server.workorder.api.ManualWorkOrderCreationPort;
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

/** 客服人工转单：B0～B8 顺序执行，工单、来源、审计和快照共享单库事务。 */
@Service
public class ConversationWorkOrderApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationWorkOrderApplicationService.class);
    private static final Set<String> ALLOWED_ROLES = Set.of("ROLE-001", "ROLE-002");
    private static final int CLAIM_ATTEMPTS = 5;

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final ConversationIdempotencyMapper idempotency;
    private final ConversationWorkOrderIdempotencyCodec codec;
    private final CurrentActorService actors;
    private final StaffConversationOwnerEligibilityPort ownerEligibility;
    private final StaffConversationPropertyEligibilityPort propertyEligibility;
    private final ManualWorkOrderCreationPort workOrders;
    private final AuditEventService auditEvents;
    private final ObjectMapper objectMapper;

    public ConversationWorkOrderApplicationService(
            ConversationRepository conversations,
            MessageRepository messages,
            ConversationIdempotencyMapper idempotency,
            ConversationWorkOrderIdempotencyCodec codec,
            CurrentActorService actors,
            StaffConversationOwnerEligibilityPort ownerEligibility,
            StaffConversationPropertyEligibilityPort propertyEligibility,
            ManualWorkOrderCreationPort workOrders,
            AuditEventService auditEvents,
            ObjectMapper objectMapper) {
        this.conversations = conversations;
        this.messages = messages;
        this.idempotency = idempotency;
        this.codec = codec;
        this.actors = actors;
        this.ownerEligibility = ownerEligibility;
        this.propertyEligibility = propertyEligibility;
        this.workOrders = workOrders;
        this.auditEvents = auditEvents;
        this.objectMapper = objectMapper;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreateResult create(UUID conversationId, tools.jackson.databind.JsonNode body, String rawKey) {
        TenantContext context = requireContext();
        CurrentActorService.InternalActor actor = requireActor(context);

        Conversation visibleConversation = conversations.findByIdInCommunity(
                context.tenantId(), context.communityId(), conversationId).orElseThrow(this::notFound);
        UUID sourceMessageId = ConversationWorkOrderCreateRequest.sourceMessageId(body);
        Message visibleMessage = messages.findByIdInConversation(context.tenantId(), context.communityId(),
                conversationId, sourceMessageId).orElseThrow(this::notFound);

        ConversationWorkOrderCreateRequest request = ConversationWorkOrderCreateRequest.parse(body);
        validateRawKey(rawKey);
        String physicalKey = codec.physicalKey(context.tenantId(), context.communityId(),
                actor.accountId(), rawKey);
        String requestHash = codec.requestHash(conversationId, sourceMessageId, request.unitId(),
                request.category(), request.description(), request.contactPhone());
        String sourceFingerprint = codec.sourceFingerprint(request.unitId(), request.category(),
                request.description(), request.contactPhone());

        Claim claim = claimOrReplay(context, actor, conversationId, sourceMessageId,
                physicalKey, requestHash);
        if (claim.replay() != null) return new CreateResult(claim.replay(), true);

        Conversation lockedConversation = conversations.lockByIdInCommunity(
                context.tenantId(), context.communityId(), conversationId).orElseThrow(this::notFound);
        if (!Conversation.STATUS_OPEN.equals(lockedConversation.getStatus())
                && !Conversation.STATUS_WAITING_STAFF.equals(lockedConversation.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "当前会话状态不允许创建工单");
        }

        Message sourceMessage = messages.findByIdInConversation(context.tenantId(), context.communityId(),
                conversationId, sourceMessageId).orElseThrow(this::notFound);
        if (!Message.SENDER_OWNER.equals(sourceMessage.getSenderType())
                && !Message.SENDER_STAFF.equals(sourceMessage.getSenderType())) {
            throw invalidSource();
        }

        ManualWorkOrderCommands.SourceFact existingSource = workOrders.findBySourceMessage(
                context.tenantId(), context.communityId(), conversationId, sourceMessageId).orElse(null);
        if (existingSource != null && existingSource.fingerprintVersion()
                != ConversationWorkOrderIdempotencyCodec.SOURCE_FINGERPRINT_VERSION) {
            throw unsupportedSourceFingerprint();
        }
        if (existingSource != null && !existingSource.initialRequestHash().equals(sourceFingerprint)) {
            ManualWorkOrderCommands.CreatedWorkOrder existing = workOrders.findStaffWorkOrder(
                    context.tenantId(), context.communityId(), existingSource.workOrderId()).orElseThrow(this::notFound);
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT,
                    "该来源消息已关联工单 " + existing.id());
        }

        lockCurrentOwnerAndUnit(context, lockedConversation, request.unitId());
        if (existingSource != null) {
            ManualWorkOrderCommands.CreatedWorkOrder existing = workOrders.findStaffWorkOrder(
                    context.tenantId(), context.communityId(), existingSource.workOrderId()).orElseThrow(this::notFound);
            complete(context, actor, conversationId, sourceMessageId, physicalKey, requestHash, existing);
            return new CreateResult(existing, false);
        }

        ManualWorkOrderCommands.CreatedWorkOrder created = workOrders.createFromConversation(
                new ManualWorkOrderCommands.Create(request.unitId(), request.category(),
                        request.description(), request.contactPhone()),
                new ManualWorkOrderCommands.ConversationSource(conversationId, sourceMessageId,
                        sourceMessage.getSenderType(),
                        ConversationWorkOrderIdempotencyCodec.SOURCE_FINGERPRINT_VERSION, sourceFingerprint));
        appendSuccessAudit(context, actor, lockedConversation, sourceMessageId, request.unitId(), created.id());
        complete(context, actor, conversationId, sourceMessageId, physicalKey, requestHash, created);
        return new CreateResult(created, false);
    }

    private Claim claimOrReplay(TenantContext context, CurrentActorService.InternalActor actor,
                                UUID conversationId, UUID sourceMessageId,
                                String physicalKey, String requestHash) {
        for (int attempt = 0; attempt < CLAIM_ATTEMPTS; attempt++) {
            if (idempotency.claimOrReclaimConversationWorkOrder(
                    context.tenantId(), physicalKey, requestHash) == 1) {
                return new Claim(null);
            }
            IdempotencyRecord existing = idempotency.lockConversationWorkOrderClaim(
                    context.tenantId(), physicalKey);
            if (existing == null) continue;
            Instant databaseNow = idempotency.selectConversationWorkOrderDatabaseTime();
            if (existing.getExpiresAt() == null || !existing.getExpiresAt().isAfter(databaseNow)) {
                if (idempotency.claimOrReclaimConversationWorkOrder(
                        context.tenantId(), physicalKey, requestHash) == 1) return new Claim(null);
                continue;
            }
            if (!requestHash.equals(existing.getRequestHash())) {
                throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                        "相同幂等键对应了不同请求");
            }
            if (IdempotencyRecord.STATUS_RUNNING.equals(existing.getStatus())) throw taskInProgress();
            if (!IdempotencyRecord.STATUS_COMPLETED.equals(existing.getStatus())) throw taskInProgress();

            WorkOrderEnvelope envelope = readEnvelope(existing.getResponse());
            if (!context.tenantId().equals(envelope.tenantId())
                    || !context.communityId().equals(envelope.communityId())
                    || !actor.accountId().equals(envelope.actorId())
                    || !conversationId.equals(envelope.conversationId())
                    || !sourceMessageId.equals(envelope.sourceMessageId())
                    || envelope.response() == null
                    || !envelope.workOrderId().equals(envelope.response().id())) {
                throw malformedSnapshot();
            }
            workOrders.findStaffWorkOrder(context.tenantId(), context.communityId(), envelope.workOrderId())
                    .orElseThrow(this::notFound);
            return new Claim(envelope.response());
        }
        throw taskInProgress();
    }

    private void lockCurrentOwnerAndUnit(TenantContext context, Conversation conversation, UUID unitId) {
        UUID ownerId = conversation.getOwnerAccountId();
        if (!ownerEligibility.lockActiveOwner(context.tenantId(), context.communityId(), ownerId)) {
            throw this.notFound();
        }
        if (conversation.getUnitId() != null && !conversation.getUnitId().equals(unitId)) {
            throw this.notFound();
        }
        if (!propertyEligibility.lockCurrentOwnerBinding(context.tenantId(), context.communityId(),
                ownerId, unitId)) {
            throw this.notFound();
        }
    }

    private void appendSuccessAudit(TenantContext context, CurrentActorService.InternalActor actor,
                                    Conversation conversation, UUID sourceMessageId,
                                    UUID unitId, UUID workOrderId) {
        auditEvents.append(new OperationsEvent(UUID.randomUUID(), context.tenantId(), context.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                actor.accountId(), actor.displayName(), conversation.getOwnerAccountId(),
                "CONVERSATION_WORK_ORDER_CREATED", null, "work_order", workOrderId,
                null, null, AuditEventService.RESULT_SUCCESS, "客服会话人工转工单",
                workOrderId.toString(), Map.of("conversationId", conversation.getId(),
                "sourceMessageId", sourceMessageId, "unitId", unitId)));
    }

    private void complete(TenantContext context, CurrentActorService.InternalActor actor,
                          UUID conversationId, UUID sourceMessageId,
                          String physicalKey, String requestHash,
                          ManualWorkOrderCommands.CreatedWorkOrder created) {
        WorkOrderEnvelope envelope = new WorkOrderEnvelope(1,
                ConversationWorkOrderIdempotencyCodec.OPERATION_ID, context.tenantId(),
                context.communityId(), actor.accountId(), conversationId, sourceMessageId,
                created.id(), created);
        if (idempotency.completeConversationWorkOrderClaim(context.tenantId(), physicalKey,
                requestHash, writeEnvelope(envelope)) != 1) throw taskInProgress();
    }

    private WorkOrderEnvelope readEnvelope(String json) {
        try {
            WorkOrderEnvelope envelope = objectMapper.readValue(json, WorkOrderEnvelope.class);
            if (envelope == null || envelope.schemaVersion() != 1
                    || !ConversationWorkOrderIdempotencyCodec.OPERATION_ID.equals(envelope.operationId())
                    || envelope.tenantId() == null || envelope.communityId() == null
                    || envelope.actorId() == null || envelope.conversationId() == null
                    || envelope.sourceMessageId() == null || envelope.workOrderId() == null) {
                throw malformedSnapshot();
            }
            return envelope;
        } catch (JacksonException | NullPointerException exception) {
            throw malformedSnapshot();
        }
    }

    private String writeEnvelope(WorkOrderEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JacksonException exception) {
            throw new IllegalStateException("客服转单幂等快照序列化失败", exception);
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
        CurrentActorService.InternalActor actor = actors.currentInternalActor()
                .orElseThrow(() -> new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权从会话创建工单"));
        if (!actor.accountId().equals(context.operatorId())) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前操作者与可信上下文不一致");
        }
        if (actor.roles() == null || actor.roles().stream().noneMatch(ALLOWED_ROLES::contains)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权从会话创建工单");
        }
        return actor;
    }

    private void validateRawKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank() || rawKey.length() > 64) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "Idempotency-Key 必填且不超过 64 字符");
        }
    }

    private BusinessException notFound() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "资源不存在或不可用");
    }

    private BusinessException invalidSource() {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                "来源消息必须由业主或客服人员发送");
    }

    private BusinessException unsupportedSourceFingerprint() {
        log.error("客服工单来源指纹版本不受支持，停止重复创建");
        return new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                "请求暂时无法处理");
    }

    private BusinessException taskInProgress() {
        return new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求正在处理中，请稍后重试");
    }

    private BusinessException malformedSnapshot() {
        log.error("客服转单幂等响应快照 envelope 无效，停止重放");
        return new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "请求暂时无法处理");
    }

    private record Claim(ManualWorkOrderCommands.CreatedWorkOrder replay) { }

    public record CreateResult(ManualWorkOrderCommands.CreatedWorkOrder response, boolean replayed) { }

    private record WorkOrderEnvelope(int schemaVersion, String operationId, UUID tenantId,
                                     UUID communityId, UUID actorId, UUID conversationId,
                                     UUID sourceMessageId, UUID workOrderId,
                                     ManualWorkOrderCommands.CreatedWorkOrder response) { }
}
