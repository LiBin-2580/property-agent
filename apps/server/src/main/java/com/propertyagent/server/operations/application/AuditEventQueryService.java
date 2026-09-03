package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.dto.AuditEventPage;
import com.propertyagent.server.operations.dto.AuditEventResponse;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 审计事件查询服务（M8-5a/5b）。
 *
 * <p>list/count 共用同一条件构造器。
 * 角色域裁剪在 M8-5b 实现，本阶段先提供基础查询。</p>
 */
@Service
public class AuditEventQueryService {

    private final AuditEventRepository auditEventRepository;

    public AuditEventQueryService(AuditEventRepository auditEventRepository) {
        this.auditEventRepository = auditEventRepository;
    }

    public AuditEventPage list(String businessDomain, String actorType, String actorId,
                                String action, String objectType, UUID objectId,
                                String result, String riskLevel, String correlationId,
                                Instant from, Instant to,
                                long offset, int limit) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return new AuditEventPage(offset, limit, 0, List.of());
        }

        List<AuditEvent> items = auditEventRepository.list(
                ctx.tenantId(), businessDomain, actorType, actorId, action,
                objectType, objectId, result, riskLevel, correlationId,
                from, to, offset, limit);
        long total = auditEventRepository.count(
                ctx.tenantId(), businessDomain, actorType, actorId, action,
                objectType, objectId, result, riskLevel, correlationId,
                from, to);

        List<AuditEventResponse> responses = items.stream()
                .map(AuditEventResponse::fromEntity)
                .toList();

        return new AuditEventPage(offset, limit, total, responses);
    }

    public AuditEventResponse getEvent(UUID eventId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "审计事件不存在或不属于当前 Tenant");
        }

        AuditEvent event = auditEventRepository.findById(ctx.tenantId(), eventId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "审计事件不存在或不属于当前 Tenant"));

        return AuditEventResponse.fromEntity(event);
    }
}
