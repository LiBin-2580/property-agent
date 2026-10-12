package com.propertyagent.server.workorder.application;

import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;
import com.propertyagent.server.workorder.api.ManualWorkOrderCreationPort;
import com.propertyagent.server.workorder.domain.ConversationWorkOrderSource;
import com.propertyagent.server.workorder.repository.ConversationWorkOrderSourceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

/** workorder.api 的公开端口实现；客户服务只看类型安全命令和投影。 */
@Service
public class ManualWorkOrderCreationService implements ManualWorkOrderCreationPort {

    private static final Set<String> ALLOWED_ROLES = Set.of("ROLE-001", "ROLE-002");

    private final WorkOrderApplicationService workOrders;
    private final ConversationWorkOrderSourceRepository sources;
    private final CurrentActorService actors;

    public ManualWorkOrderCreationService(WorkOrderApplicationService workOrders,
                                          ConversationWorkOrderSourceRepository sources,
                                          CurrentActorService actors) {
        this.workOrders = workOrders;
        this.sources = sources;
        this.actors = actors;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ManualWorkOrderCommands.CreatedWorkOrder createFromConversation(
            ManualWorkOrderCommands.Create command,
            ManualWorkOrderCommands.ConversationSource source) {
        requireTransaction();
        TenantContext context = requireContext();
        sources.activateContext(context.tenantId(), context.communityId());
        ManualWorkOrderCommands.CreatedWorkOrder created = workOrders.createManualWorkOrderCore(command);
        sources.insert(new ConversationWorkOrderSource(UUID.randomUUID(), context.tenantId(),
                context.communityId(), source.conversationId(), source.sourceMessageId(),
                source.senderType(), created.id(), source.fingerprintVersion(), source.initialRequestHash(),
                context.operatorId(), Instant.now()));
        return created;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<ManualWorkOrderCommands.SourceFact> findBySourceMessage(
            UUID tenantId, UUID communityId, UUID conversationId, UUID sourceMessageId) {
        requireTransaction();
        activateRequestedContext(tenantId, communityId);
        return sources.findBySourceMessage(tenantId, communityId, conversationId, sourceMessageId)
                .map(this::sourceFact);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<ManualWorkOrderCommands.CreatedWorkOrder> findStaffWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId) {
        requireTransaction();
        activateRequestedContext(tenantId, communityId);
        return Optional.ofNullable(workOrders.findManualStaffWorkOrder(tenantId, communityId, workOrderId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public List<ManualWorkOrderCommands.SourceSummary> listConversationSources(
            UUID tenantId, UUID communityId, UUID conversationId) {
        requireTransaction();
        activateRequestedContext(tenantId, communityId);
        return sources.listByConversation(tenantId, communityId, conversationId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<ManualWorkOrderCommands.SourceFact> findByWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId) {
        requireTransaction();
        activateRequestedContext(tenantId, communityId);
        return sources.findByWorkOrder(tenantId, communityId, workOrderId).map(this::sourceFact);
    }

    private ManualWorkOrderCommands.SourceFact sourceFact(ConversationWorkOrderSource source) {
        return new ManualWorkOrderCommands.SourceFact(source.conversationId(), source.sourceMessageId(),
                source.senderType(), source.workOrderId(), source.fingerprintVersion(),
                source.initialRequestHash(), source.createdAt());
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null) {
            throw new IllegalStateException("人工转单端口缺少可信内部操作者上下文");
        }
        CurrentActorService.InternalActor actor = actors.currentInternalActor().orElse(null);
        if (actor == null || !context.operatorId().equals(actor.accountId())
                || actor.roles() == null || actor.roles().stream().noneMatch(ALLOWED_ROLES::contains)) {
            throw new IllegalStateException("人工转单端口仅允许当前客服角色访问");
        }
        return context;
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("人工工单来源端口必须加入调用方事务");
        }
    }

    private void activateRequestedContext(UUID tenantId, UUID communityId) {
        TenantContext context = requireContext();
        if (!context.tenantId().equals(tenantId) || !context.communityId().equals(communityId)) {
            throw new IllegalStateException("来源查询双域必须来自当前可信上下文");
        }
        sources.activateContext(tenantId, communityId);
    }
}
