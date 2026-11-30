package com.propertyagent.server.workorder.application;

import com.propertyagent.server.identity.api.RepairerSkillProfiles;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.RepairDispatchEligibility;
import com.propertyagent.server.workorder.domain.WorkOrderAssignment;
import com.propertyagent.server.workorder.repository.RepairDispatchRepository;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class RepairDispatchEligibilityService implements RepairDispatchEligibility {
    private final RepairerSkillProfiles profiles;
    private final RepairDispatchRepository dispatch;
    private final WorkOrderRepository orders;

    public RepairDispatchEligibilityService(RepairerSkillProfiles profiles, RepairDispatchRepository dispatch,
                                           WorkOrderRepository orders) {
        this.profiles = profiles;
        this.dispatch = dispatch;
        this.orders = orders;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Candidate> listAvailable(TenantContext scope, UUID workOrderId) {
        return eligibleCandidates(scope, workOrderId, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Candidate> matching(TenantContext scope, UUID workOrderId, String category, boolean lockProfiles) {
        return eligibleCandidates(scope, workOrderId, lockProfiles).stream().filter(c -> c.matches(category)).toList();
    }

    private List<Candidate> eligibleCandidates(TenantContext scope, UUID workOrderId, boolean lockProfiles) {
        var activeProfiles = profiles.listActive(scope, lockProfiles);
        if (activeProfiles.isEmpty()) {
            return List.of();
        }
        var rejected = orders.listAssignments(scope.tenantId(), workOrderId).stream()
                .filter(a -> WorkOrderAssignment.STATUS_REJECTED.equals(a.getStatus()))
                .map(WorkOrderAssignment::getRepairerId).collect(Collectors.toSet());
        var load = dispatch.activeOrders(scope);
        return activeProfiles.stream()
                .filter(s -> s.profile().onDuty() && !rejected.contains(s.accountId()))
                .map(s -> new Candidate(s.accountId(), s.profile().primarySkill(), s.profile().secondarySkills(),
                        load.getOrDefault(s.accountId(), 0), s.profile().maxActiveOrders()))
                .filter(c -> c.activeOrders() < c.maxActiveOrders())
                .sorted(Comparator.comparingInt(Candidate::activeOrders).thenComparing(Candidate::accountId))
                .toList();
    }
}
