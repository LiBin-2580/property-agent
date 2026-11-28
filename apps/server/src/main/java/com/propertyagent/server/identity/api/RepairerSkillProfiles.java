package com.propertyagent.server.identity.api;

import com.propertyagent.server.shared.TenantContext;

import java.util.List;
import java.util.UUID;

/** Identity-owned repair skills for active ROLE-004 accounts in the trusted scope. */
public interface RepairerSkillProfiles {
    List<ScopedProfile> listActive(TenantContext scope, boolean lockProfiles);

    enum Skill {
        PLUMBING, ELECTRICAL, APPLIANCE, DECORATION, LOCK_HARDWARE, PUBLIC_FACILITY, GENERAL
    }

    record Profile(Skill primarySkill, List<Skill> secondarySkills, boolean onDuty, int maxActiveOrders) {
        public Profile {
            secondarySkills = List.copyOf(secondarySkills);
        }
    }

    record ScopedProfile(UUID accountId, Profile profile) {}
}
