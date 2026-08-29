package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.collection.application.ServiceDisputeApplicationService;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CollectionResumeExecutor implements ApprovalActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(CollectionResumeExecutor.class);
    private static final String ACTION_TYPE = "COLLECTION_RESUME";

    private final ServiceDisputeApplicationService disputeService;
    private final ServiceDisputeRepository disputeRepository;

    public CollectionResumeExecutor(ServiceDisputeApplicationService disputeService,
                                     ServiceDisputeRepository disputeRepository) {
        this.disputeService = disputeService;
        this.disputeRepository = disputeRepository;
    }

    @Override
    public String actionType() { return ACTION_TYPE; }

    @Override
    public void validate(ApprovalActionContext context) {
        UUID disputeId = context.targetId();
        ServiceDispute dispute = disputeRepository.findById(context.tenantId(), disputeId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "争议不存在"));
        if (!ServiceDispute.STATUS_RECOVERY_PENDING.equals(dispute.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "争议不在 RECOVERY_PENDING 状态");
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
