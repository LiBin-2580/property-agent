package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.dto.KnowledgeOutboundSettingsResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeOutboundSettingsUpdateRequest;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository.Settings;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 小区级知识外发安全开关（P018 §6.2/ADR-025）。
 *
 * <p>默认全部关闭；仅 ROLE-001 读写，PUT 以 {@code version} 乐观锁控制并发，
 * 变更与含 {@code before/after} 差量的审计事件在同一事务提交。</p>
 */
@Service
public class KnowledgeOutboundSettingsApplicationService {

    private static final Logger log =
            LoggerFactory.getLogger(KnowledgeOutboundSettingsApplicationService.class);

    private final KnowledgeOutboundSettingsRepository repository;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService audits;

    public KnowledgeOutboundSettingsApplicationService(KnowledgeOutboundSettingsRepository repository,
                                                       KnowledgeReadAccessService readAccess,
                                                       AuditEventService audits) {
        this.repository = repository;
        this.readAccess = readAccess;
        this.audits = audits;
    }

    /** 读取当前小区开关；行缺失时返回默认关闭（不隐式创建）。 */
    @Transactional(readOnly = true)
    public KnowledgeOutboundSettingsResponse getSettings() {
        TenantContext context = requireManager();
        return repository.find(context.tenantId(), context.communityId())
                .map(KnowledgeOutboundSettingsApplicationService::toResponse)
                .orElseGet(() -> new KnowledgeOutboundSettingsResponse(false, false, 0, null));
    }

    /** 更新开关；版本不匹配返回 409 VERSION_CONFLICT。 */
    @Transactional
    public KnowledgeOutboundSettingsResponse updateSettings(KnowledgeOutboundSettingsUpdateRequest request) {
        TenantContext context = requireManager();
        var existing = repository.find(context.tenantId(), context.communityId());
        Settings before = existing.orElseGet(() -> new Settings(false, false, 0, null));
        int changed;
        if (existing.isPresent()) {
            if (before.version() != request.version()) {
                throw versionConflict();
            }
            changed = repository.update(context.tenantId(), context.communityId(), request.version(),
                    Boolean.TRUE.equals(request.curationOutboundEnabled()),
                    Boolean.TRUE.equals(request.internalWikiOutboundEnabled()), context.operatorId());
        } else {
            if (request.version() != 0) {
                throw versionConflict();
            }
            changed = repository.insert(context.tenantId(), context.communityId(),
                    Boolean.TRUE.equals(request.curationOutboundEnabled()),
                    Boolean.TRUE.equals(request.internalWikiOutboundEnabled()), context.operatorId());
        }
        if (changed != 1) {
            throw versionConflict();
        }
        Settings after = repository.find(context.tenantId(), context.communityId())
                .orElseThrow(KnowledgeOutboundSettingsApplicationService::versionConflict);
        audits.append(new OperationsEvent(UUID.randomUUID(), context.tenantId(), context.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                context.operatorId(), null, null, "KNOWLEDGE_OUTBOUND_SETTINGS_UPDATED", "L2",
                "knowledge_outbound_setting", context.communityId(), null, null,
                AuditEventService.RESULT_SUCCESS, null, null, auditContext(before, after)));
        log.info("更新知识外发开关 operatorId={} curationOutboundEnabled={} internalWikiOutboundEnabled={}",
                context.operatorId(), after.curationOutboundEnabled(), after.internalWikiOutboundEnabled());
        return toResponse(after);
    }

    private TenantContext requireManager() {
        return readAccess.requireManager("仅物业经理可配置知识外发开关").context();
    }

    private static Map<String, Object> auditContext(Settings before, Settings after) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("before", describe(before));
        context.put("after", describe(after));
        return context;
    }

    private static Map<String, Object> describe(Settings settings) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("curationOutboundEnabled", settings.curationOutboundEnabled());
        values.put("internalWikiOutboundEnabled", settings.internalWikiOutboundEnabled());
        values.put("version", settings.version());
        return values;
    }

    private static KnowledgeOutboundSettingsResponse toResponse(Settings settings) {
        return new KnowledgeOutboundSettingsResponse(settings.curationOutboundEnabled(),
                settings.internalWikiOutboundEnabled(), settings.version(), settings.updatedAt());
    }

    private static BusinessException versionConflict() {
        return new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "外发开关已被其他操作更新，请重新读取");
    }
}
