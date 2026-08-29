package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * COLLECTION_RESUME 审批执行器（M7-5，FR-COL-008）。
 *
 * <p>校验争议状态/version → 关闭争议 → 恢复任务。仅 ROLE-003 可批准。</p>
 */
@Component
public class CollectionResumeExecutor implements ApprovalActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(CollectionResumeExecutor.class);

    private final ServiceDisputeApplicationService disputeService;
    private final ServiceDisputeRepository disputeRepository;

    public CollectionResumeExecutor(ServiceDisputeApplicationService disputeService,
                                     ServiceDisputeRepository disputeRepository) {
        this.disputeService = disputeService;
        this.disputeRepository = disputeRepository;
    }

    @Override
    public String actionType() {
        return "COLLECTION_RESUME";
    }

    @Override
    public void validate(ApprovalActionContext context) {
        UUID disputeId = context.targetId();
        ServiceDispute dispute = disputeRepository.findById(context.tenantId(), disputeId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "争议不存在"));

        if (!ServiceDispute.STATUS_RECOVERY_PENDING.equals(dispute.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "争议不在 RECOVERY_PENDING 状态");
        }

        if (dispute.getVersion() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "争议版本已变化");
        }
    }

    @Override
    public void execute(ApprovalActionContext context) {
        log.info("执行恢复催缴 disputeId={} actorId={}", context.targetId(), context.actorId());
        disputeService.closeDisputeAndResume(context.tenantId(), context.targetId(), context.actorId());
    }
}
