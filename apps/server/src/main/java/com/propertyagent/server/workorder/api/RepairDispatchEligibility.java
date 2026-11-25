package com.propertyagent.server.workorder.api;

import com.propertyagent.server.identity.api.RepairerSkillProfiles.Skill;
import com.propertyagent.server.shared.TenantContext;

import java.util.List;
import java.util.UUID;

/** Deterministic repair eligibility, evaluated inside the work order scope. */
public interface RepairDispatchEligibility {
    List<Candidate> listAvailable(TenantContext scope, UUID workOrderId);

    /** Lock profiles in the surrounding write transaction before calculating current load. */
    List<Candidate> matching(TenantContext scope, UUID workOrderId, String category, boolean lockProfiles);

    record Candidate(UUID accountId, Skill primarySkill, List<Skill> secondarySkills,
                     int activeOrders, int maxActiveOrders) {
        public Candidate {
            secondarySkills = List.copyOf(secondarySkills);
        }

        public boolean isPrimary(String category) {
            return primarySkill.name().equals(category);
        }

        public boolean matches(String category) {
            return isPrimary(category) || secondarySkills.stream().anyMatch(skill -> skill.name().equals(category));
        }
    }
}
