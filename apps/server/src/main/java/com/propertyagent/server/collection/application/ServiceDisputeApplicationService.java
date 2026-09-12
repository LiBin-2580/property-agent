package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 服务争议应用服务（M7-4）。
 *
 * <p>状态机：OPEN → SERVICE_RESOLVED → RECOVERY_PENDING → CLOSED。
 * OPEN 后暂停该 unit 全部 ACTIVE 催缴任务。
 * 同 unit 同一时间只允许一个未关闭争议（部分唯一索引）。
 * 仅 RECOVERY_PENDING 经审批后可以关闭并恢复催缴。</p>
 */
@Service
public class ServiceDisputeApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ServiceDisputeApplicationService.class);

    private static final UUID SYSTEM_REQUESTER_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final ServiceDisputeRepository disputeRepository;
    private final CollectionTaskRepository taskRepository;
    private final ConversationUnitQueryService unitQueryService;
    private final ApprovalRequestService approvalRequestService;
    private final WorkOrderQueryService workOrderQueryService;
    private final CollectionUnitLockService unitLockService;

    public ServiceDisputeApplicationService(ServiceDisputeRepository disputeRepository,
                                             CollectionTaskRepository taskRepository,
                                             ConversationUnitQueryService unitQueryService,
                                             ApprovalRequestService approvalRequestService,
                                             WorkOrderQueryService workOrderQueryService,
                                             CollectionUnitLockService unitLockService) {
        this.disputeRepository = disputeRepository;
        this.taskRepository = taskRepository;
        this.unitQueryService = unitQueryService;
        this.approvalRequestService = approvalRequestService;
        this.workOrderQueryService = workOrderQueryService;
        this.unitLockService = unitLockService;
    }

    // ── 查询 ──

    @Transactional(readOnly = true)
    public CollectionDtos.ServiceDisputePage listDisputes(UUID tenantId, String status, long offset, int limit) {
        List<String> statuses = status != null ? List.of(status) :
                List.of(ServiceDispute.STATUS_OPEN, ServiceDispute.STATUS_SERVICE_RESOLVED,
                        ServiceDispute.STATUS_RECOVERY_PENDING);
        long total = disputeRepository.countByStatuses(tenantId, statuses);
        List<CollectionDtos.ServiceDisputeResponse> items = disputeRepository
                .findByStatuses(tenantId, statuses, offset, limit).stream()
                .map(this::toResponse)
                .toList();
        return new CollectionDtos.ServiceDisputePage(offset, limit, total, items);
    }

    @Transactional(readOnly = true)
    public CollectionDtos.ServiceDisputeResponse getDispute(UUID tenantId, UUID disputeId) {
        ServiceDispute d = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));
        return toResponse(d);
    }

    // ── 命令 ──

    /**
     * 创建服务争议（OPEN 状态），暂停该 unit 全部 ACTIVE 催缴任务。
     *
     * <p>同 unit 同一时间只允许一个 OPEN 争议，冲突抛 409。</p>
     */
    @Transactional
    public CollectionDtos.ServiceDisputeResponse createDispute(UUID tenantId, UUID communityId,
                                                                UUID unitId, UUID ownerAccountId,
                                                                String reason,
                                                                UUID sourceMessageId,
                                                                UUID relatedWorkOrderId) {
        // 验证 unit 属于当前 tenant/community（FK 前置检查，区分 404 和 409）
        if (unitQueryService.findUnitLocation(tenantId, communityId, unitId) == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "房屋不存在或不属于当前社区");
        }
        if (relatedWorkOrderId != null) {
            workOrderQueryService
                    .findBrief(tenantId, communityId, relatedWorkOrderId)
                    .filter(brief -> unitId.equals(brief.unitId()))
                    .orElseThrow(() -> new BusinessException(
                            "NOT_FOUND", HttpStatus.NOT_FOUND, "关联工单不存在或不属于该房屋"));
        }

        // ownerAccountId 可从催缴任务上下文推导（调用方可传 null）
        UUID effectiveOwnerId = ownerAccountId;
        if (effectiveOwnerId == null) {
            effectiveOwnerId = taskRepository.findByUnitId(tenantId, unitId).stream()
                    .findFirst()
                    .map(CollectionTask::getOwnerAccountId)
                    .orElse(null);
        }

        unitLockService.lock(tenantId, unitId);

        ServiceDispute dispute = new ServiceDispute();
        dispute.setId(UUID.randomUUID());
        dispute.setTenantId(tenantId);
        dispute.setCommunityId(communityId);
        dispute.setUnitId(unitId);
        dispute.setOwnerAccountId(effectiveOwnerId);
        dispute.setReason(reason);
        dispute.setSourceMessageId(sourceMessageId);
        dispute.setRelatedWorkOrderId(relatedWorkOrderId);
        dispute.setStatus(ServiceDispute.STATUS_OPEN);
        dispute.setPausedAt(Instant.now());
        dispute.setCreatedAt(Instant.now());
        dispute.setUpdatedAt(Instant.now());

        try {
            disputeRepository.insert(dispute);
        } catch (DataIntegrityViolationException ex) {
            // 仅唯一约束冲突映射为 409，其他完整性错误（如 FK）向上抛出
            if (ex.getMessage() != null && ex.getMessage().contains("uq_service_dispute")) {
                throw new BusinessException("DUPLICATE_DISPUTE", HttpStatus.CONFLICT,
                        "该房屋已有未关闭的服务争议");
            }
            throw ex;
        }

        // 暂停该 unit 的全部 ACTIVE 催缴任务
        int pausedCount = taskRepository.pauseAllByUnitId(tenantId, unitId, "DISPUTE");
        log.info("创建服务争议 disputeId={} unitId={} 暂停催缴任务 {} 个",
                dispute.getId(), unitId, pausedCount);

        return toResponse(dispute);
    }

    /** 以审批目标版本原子关闭 RECOVERY_PENDING 争议并恢复其暂停任务。 */
    @Transactional
    public void closeDisputeAndResume(UUID tenantId, UUID disputeId,
                                      long expectedVersion, UUID actorId) {
        ServiceDispute initial = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));
        unitLockService.lock(tenantId, initial.getUnitId());
        ServiceDispute current = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "争议不存在"));
        if (!ServiceDispute.STATUS_RECOVERY_PENDING.equals(current.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "争议不在 RECOVERY_PENDING 状态");
        }
        if (!java.util.Objects.equals(current.getVersion(), expectedVersion)) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "争议版本已变化");
        }
        Instant decidedAt = Instant.now();
        if (disputeRepository.closeRecoveryPending(
                tenantId, disputeId, expectedVersion,
                actorId != null ? actorId.toString() : "系统", decidedAt) != 1) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "争议版本已变化");
        }
        int resumed = taskRepository.resumeDisputePausedByUnitId(tenantId, current.getUnitId());
        log.info("恢复争议暂停任务 disputeId={} count={}", disputeId, resumed);
        log.info("争议已关闭并恢复催缴 disputeId={} tenantId={}", disputeId, tenantId);
    }

    /**
     * 工单验收关闭后，争议进入 SERVICE_RESOLVED 状态。
     */
    @Transactional
    public void markServiceResolved(UUID tenantId, UUID disputeId) {
        ServiceDispute dispute = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));

        if (!ServiceDispute.STATUS_OPEN.equals(dispute.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "仅 OPEN 状态的争议可标记为服务已解决");
        }

        dispute.setStatus(ServiceDispute.STATUS_SERVICE_RESOLVED);
        dispute.setUpdatedAt(Instant.now());
        disputeRepository.update(dispute);
        log.info("争议已标记为服务已解决 disputeId={}", disputeId);
    }

    /**
     * 建议恢复催缴，争议进入 RECOVERY_PENDING 状态。
     */
    @Transactional
    public void markRecoveryPending(UUID tenantId, UUID disputeId, String suggestion) {
        ServiceDispute dispute = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));

        if (!ServiceDispute.STATUS_SERVICE_RESOLVED.equals(dispute.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "仅 SERVICE_RESOLVED 状态的争议可建议恢复催缴");
        }

        dispute.setStatus(ServiceDispute.STATUS_RECOVERY_PENDING);
        dispute.setRecoverySuggestion(suggestion);
        dispute.setRecoverySuggestedAt(Instant.now());
        dispute.setUpdatedAt(Instant.now());
        if (disputeRepository.update(dispute) != 1) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "争议版本已变化");
        }

        // 审批创建必须与状态转换同事务；失败向上抛出并回滚 RECOVERY_PENDING。
        ApprovalRequestService.Created created = approvalRequestService.createCollectionResume(
                tenantId, dispute.getCommunityId(),
                dispute.getId(), dispute.getVersion(),
                "恢复催缴争议 disputeId=" + disputeId,
                null, null,
                ApprovalRequestService.RequesterType.AGENT,
                SYSTEM_REQUESTER_ID, "Collection Agent");
        log.info("争议已建议恢复催缴并创建审批 disputeId={} approvalId={}", disputeId, created.id());
    }

    /** 审批未执行时 RECOVERY_PENDING → SERVICE_RESOLVED，允许重新发起建议。 */
    @Transactional
    public void returnRecoveryToServiceResolved(UUID tenantId, UUID disputeId) {
        ServiceDispute dispute = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));
        if (!ServiceDispute.STATUS_RECOVERY_PENDING.equals(dispute.getStatus())) {
            return;
        }
        dispute.setStatus(ServiceDispute.STATUS_SERVICE_RESOLVED);
        dispute.setRecoverySuggestion(null);
        dispute.setRecoverySuggestedAt(null);
        dispute.setUpdatedAt(Instant.now());
        if (disputeRepository.update(dispute) != 1) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "争议版本已变化");
        }
    }

    private CollectionDtos.ServiceDisputeResponse toResponse(ServiceDispute d) {
        CollectionDtos.Decision decision = null;
        if (d.getDecisionOutcome() != null) {
            decision = new CollectionDtos.Decision(
                    d.getDecisionOutcome(), d.getDecidedBy(), d.getDecidedAt());
        }
        return new CollectionDtos.ServiceDisputeResponse(
                d.getId(), d.getUnitId(), null, d.getReason(), d.getStatus(),
                d.getSourceMessageId(), d.getRelatedWorkOrderId(),
                d.getPausedAt(), d.getPausedBy(),
                d.getRecoverySuggestion(), d.getRecoverySuggestedAt(),
                decision, String.valueOf(d.getVersion()), d.getCreatedAt());
    }
}
