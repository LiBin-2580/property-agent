package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.RepairerSkillProfiles;
import com.propertyagent.server.identity.repository.RepairerSkillProfileRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RepairerSkillProfileService implements RepairerSkillProfiles {
    private final RepairerSkillProfileRepository profiles;
    private final AuditEventService audit;

    public RepairerSkillProfileService(RepairerSkillProfileRepository profiles, AuditEventService audit) {
        this.profiles = profiles;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Profile find(UUID accountId) {
        var scope = managerScope();
        profiles.activateContext(scope);
        return profiles.find(scope, accountId).orElseThrow(RepairerSkillProfileService::missing);
    }

    @Transactional
    public Profile replace(UUID accountId, Profile profile) {
        var scope = managerScope();
        if (profile.primarySkill() == null || profile.secondarySkills().size() > 6
                || new HashSet<>(profile.secondarySkills()).size() != profile.secondarySkills().size()
                || profile.secondarySkills().contains(profile.primarySkill())
                || profile.maxActiveOrders() < 1 || profile.maxActiveOrders() > 50) {
            throw new BusinessException("VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY, "维修技能档案参数无效");
        }
        profiles.activateContext(scope);
        if (!profiles.lockActiveRepairer(scope, accountId)) {
            throw missing();
        }
        if (profiles.save(scope, accountId, profile)) {
            audit.append(new OperationsEvent(
                    UUID.randomUUID(), scope.tenantId(), scope.communityId(), Instant.now(),
                    AuditEventService.DOMAIN_IDENTITY, AuditEventService.ACTOR_STAFF,
                    scope.operatorId(), null, accountId, "REPAIRER_SKILL_PROFILE_UPDATED", null,
                    "internal_account", accountId, null, null,
                    AuditEventService.RESULT_SUCCESS, null, null, Map.of()));
        }
        return profile;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ScopedProfile> listActive(TenantContext scope, boolean lockProfiles) {
        var current = TenantContext.current();
        if (current == null || !current.tenantId().equals(scope.tenantId())
                || !current.communityId().equals(scope.communityId())) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "维修技能查询范围不匹配");
        }
        profiles.activateContext(scope);
        if (lockProfiles) {
            // Account and profile updates take these locks in the same order.
            // Re-read active roles and status after waiting for any account update to commit.
            profiles.lockScopedAccounts(scope);
        }
        return profiles.listActive(scope, lockProfiles);
    }

    private static TenantContext managerScope() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var scope = TenantContext.current();
        if (auth == null || !auth.isAuthenticated() || scope == null || scope.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "缺少可信登录上下文");
        }
        if (auth.getAuthorities().stream().noneMatch(a -> "ROLE-001".equals(a.getAuthority()))) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权管理维修技能档案");
        }
        return scope;
    }

    private static BusinessException missing() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "维修人员或技能档案不存在");
    }
}
