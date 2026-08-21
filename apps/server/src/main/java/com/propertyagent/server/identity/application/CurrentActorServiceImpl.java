package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.CurrentActorService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * {@link CurrentActorService} 实现（依赖倒置：契约在 identity.api，实现留内部）。
 *
 * <p>从 SecurityContext 读取 {@link InternalAccountPrincipal}（P004-M3-2
 * 审查建议 6：客服消息 sender_name 来源）；业主/未认证返回 empty。</p>
 */
@Service
public class CurrentActorServiceImpl implements CurrentActorService {

    @Override
    public Optional<InternalActor> currentInternalActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof InternalAccountPrincipal principal) {
            return Optional.of(new InternalActor(principal.accountId(), principal.displayName(),
                    principal.roles()));
        }
        return Optional.empty();
    }
}