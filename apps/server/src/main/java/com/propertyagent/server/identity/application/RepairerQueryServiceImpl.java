package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.identity.repository.InternalAccountRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class RepairerQueryServiceImpl implements RepairerQueryService {
    private final InternalAccountRepository repository;
    public RepairerQueryServiceImpl(InternalAccountRepository repository) { this.repository = repository; }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID repairerId) {
        return repository.isActiveRepairer(tenantId, communityId, repairerId);
    }

    /** HTTP 查询只使用可信登录双域，角色门禁在应用层再次验证。 */
    @Transactional(readOnly = true)
    public List<RepairerCandidate> listAssignmentCandidates() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var ctx = TenantContext.current();
        if (auth == null || !auth.isAuthenticated() || ctx == null || ctx.tenantId() == null
                || ctx.communityId() == null || ctx.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "缺少可信登录上下文");
        }
        if (auth.getAuthorities().stream().noneMatch(a -> "ROLE-001".equals(a.getAuthority())
                || "ROLE-002".equals(a.getAuthority()))) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权查询派单候选");
        }
        return listActiveRepairers(ctx.tenantId(), ctx.communityId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<RepairerCandidate> listActiveRepairers(UUID tenantId, UUID communityId) {
        return repository.listActiveRepairers(tenantId, communityId).stream()
                .map(info -> new RepairerCandidate(info.id(), info.displayName()))
                .toList();
    }
}
