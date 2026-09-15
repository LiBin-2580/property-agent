package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import com.propertyagent.server.operations.repository.OperationsIdempotencyMapper;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 失败任务接管命令服务（M8-3e）。
 *
 * <p>原子操作：创建 FAILED_TASK WorkItem + FAILED→TAKEN_OVER 状态转换。
 * 幂等使用 idempotency_record（operations 模块内自实现，不依赖 agentbridge.repository）。</p>
 */
@Service
public class FailedTaskTakeoverService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskTakeoverService.class);
    private static final String NAMESPACE = "failed-task:takeover:";
    private static final int MAX_CLAIM_RETRIES = 3;

    private final FailedTaskRepository failedTaskRepository;
    private final WorkItemService workItemService;
    private final OperationsIdempotencyMapper idempotencyMapper;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public FailedTaskTakeoverService(FailedTaskRepository failedTaskRepository,
                                      WorkItemService workItemService,
                                      OperationsIdempotencyMapper idempotencyMapper,
                                      ObjectMapper objectMapper,
                                      ApplicationEventPublisher eventPublisher) {
        this.failedTaskRepository = failedTaskRepository;
        this.workItemService = workItemService;
        this.idempotencyMapper = idempotencyMapper;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public FailedTaskResponse takeover(UUID failedTaskId, String idempotencyKey,
                                        String ifMatch, String requestHash) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        // 幂等重放、处理中和冲突响应同样可能暴露 FailedTask 快照，
        // 因此必须先完成对象存在性与业务域授权校验。
        authorizeTarget(ctx, failedTaskId);

        String storageKey = toStorageKey(idempotencyKey);
        String effectiveRequestHash = generateRequestHash(failedTaskId, ifMatch);
        String tenantStr = ctx.tenantId().toString();

        // 1. 原子 claim
        int claimed = idempotencyMapper.atomicClaim(tenantStr, storageKey, effectiveRequestHash);

        if (claimed == 1) {
            // claim 成功 → 执行业务 → complete
            return executeAndComplete(ctx, failedTaskId, ifMatch, tenantStr, storageKey, effectiveRequestHash);
        }

        // 2. claim=0 → 读取现有记录
        return handleExistingRecord(ctx, failedTaskId, ifMatch, tenantStr, storageKey, effectiveRequestHash, 0);
    }

    private FailedTaskResponse executeAndComplete(TenantContext ctx, UUID failedTaskId, String ifMatch,
                                                   String tenantStr, String storageKey, String requestHash) {
        try {
            FailedTaskResponse result = doTakeover(ctx, failedTaskId, ifMatch);
            String json = serializeResponse(result);
            int completed = idempotencyMapper.complete(tenantStr, storageKey, requestHash, json);
            if (completed != 1) {
                throw new IdempotencyStateException("幂等完成标记受影响行数异常: expected 1, got " + completed, null);
            }
            return result;
        } catch (BusinessException e) {
            deleteRunningIfMatch(tenantStr, storageKey, requestHash);
            throw e;
        } catch (RuntimeException e) {
            deleteRunningIfMatch(tenantStr, storageKey, requestHash);
            throw e;
        }
    }

    private FailedTaskResponse handleExistingRecord(TenantContext ctx, UUID failedTaskId, String ifMatch,
                                                     String tenantStr, String storageKey, String requestHash,
                                                     int retryCount) {
        List<Map<String, Object>> existingList =
                idempotencyMapper.findListByKey(tenantStr, storageKey);

        if (existingList.isEmpty()) {
            if (retryCount >= MAX_CLAIM_RETRIES) {
                throw new IdempotencyStateException(
                        "幂等记录并发状态异常，已达最大重试次数: " + MAX_CLAIM_RETRIES, null);
            }
            int reClaimed = idempotencyMapper.atomicClaim(tenantStr, storageKey, requestHash);
            if (reClaimed == 1) {
                return executeAndComplete(ctx, failedTaskId, ifMatch, tenantStr, storageKey, requestHash);
            }
            return handleExistingRecord(ctx, failedTaskId, ifMatch, tenantStr, storageKey, requestHash, retryCount + 1);
        }

        Map<String, Object> record = existingList.get(0);
        String storedStatus = (String) record.get("status");
        String storedRequestHash = (String) record.get("request_hash");

        if (!requestHash.equals(storedRequestHash)) {
            throw conflict(ctx, failedTaskId, "IDEMPOTENCY_CONFLICT", "幂等键载荷冲突");
        }

        // 未过期 RUNNING → 处理中
        if ("RUNNING".equals(storedStatus)) {
            throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
        }

        // COMPLETED + 同载荷 → 重放
        log.debug("takeover_idempotent_replay tenantId={} key={}", ctx.tenantId(), storageKey);
        return deserializeResponse(record.get("response"));
    }

    private FailedTaskResponse doTakeover(TenantContext ctx, UUID failedTaskId, String ifMatch) {
        FailedTask ft = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "失败任务不存在或不属于当前 Tenant"));

        validateDomainAccess(ft.getBusinessDomain());

        long expectedVersion;
        try {
            expectedVersion = ifMatch != null ? Long.parseLong(ifMatch) : -1;
        } catch (NumberFormatException e) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效");
        }
        if (expectedVersion < 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号必填");
        }

        if (!FailedTask.STATUS_FAILED.equals(ft.getStatus())) {
            throw new FailedTaskConflictException("STATE_CONFLICT",
                    "当前状态不允许接管: status=" + ft.getStatus(),
                    FailedTaskQueryService.toResponse(ft));
        }

        String businessKey = "failed-task:takeover:" + failedTaskId;
        UUID workItemId = workItemService.createWorkItemIfAbsent(
                ctx.tenantId(), ctx.communityId(),
                "FAILED_TASK", failedTaskId,
                "失败任务接管: " + ft.getSourceType() + "/" + ft.getSourceId(),
                ctx.operatorId(), businessKey, ft.getBusinessDomain());

        int rows = failedTaskRepository.takeoverWithVersion(
                ctx.tenantId(), ctx.communityId(), failedTaskId,
                expectedVersion, ctx.operatorId(), workItemId);

        if (rows == 0) {
            FailedTask current = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                    .orElse(ft);
            throw new FailedTaskConflictException("VERSION_CONFLICT",
                    "版本冲突，当前版本=" + current.getVersion(),
                    FailedTaskQueryService.toResponse(current));
        }

        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                ft.getBusinessDomain(),
                AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null, null,
                "FAILED_TASK_TAKEN_OVER", null,
                "failed_task", failedTaskId,
                FailedTask.STATUS_FAILED, FailedTask.STATUS_TAKEN_OVER,
                AuditEventService.RESULT_SUCCESS,
                null, ft.getCorrelationId(),
                Map.of("sourceType", ft.getSourceType(),
                        "sourceId", ft.getSourceId().toString(),
                        "workItemId", workItemId.toString())));

        FailedTask updated = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElse(ft);
        log.info("takeover_succeeded failedTaskId={} workItemId={} version={}",
                failedTaskId, workItemId, updated.getVersion());
        return FailedTaskQueryService.toResponse(updated);
    }

    static String generateRequestHash(UUID failedTaskId, String ifMatch) {
        String raw = failedTaskId + "|" + (ifMatch != null ? ifMatch : "");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private String toStorageKey(String rawKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String hash = HexFormat.of().formatHex(digest.digest(rawKey.getBytes(StandardCharsets.UTF_8)));
            return NAMESPACE + hash;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private void deleteRunningIfMatch(String tenantStr, String storageKey, String requestHash) {
        try {
            idempotencyMapper.deleteRunningIfMatch(tenantStr, storageKey, requestHash);
        } catch (Exception ex) {
            log.warn("清理 RUNNING 幂等记录失败", ex);
        }
    }

    private String serializeResponse(FailedTaskResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            throw new IllegalStateException("幂等响应序列化失败: " + ex.getMessage(), ex);
        }
    }

    private FailedTaskResponse deserializeResponse(Object responseJson) {
        if (responseJson == null) {
            throw new IdempotencyStateException("幂等响应快照为空，无法重放", null);
        }
        try {
            return objectMapper.readValue(responseJson.toString(), FailedTaskResponse.class);
        } catch (Exception ex) {
            throw new IdempotencyStateException("幂等响应反序列化失败: " + ex.getMessage(), ex);
        }
    }

    private void validateDomainAccess(String businessDomain) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return;
        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        if (roles.contains("ROLE-001")) return;
        Set<String> allowed = new java.util.HashSet<>();
        if (roles.contains("ROLE-002")) allowed.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        if (roles.contains("ROLE-003")) {
            allowed.add(AuditEventService.DOMAIN_BILLING);
            allowed.add(AuditEventService.DOMAIN_COLLECTION);
        }
        if (!allowed.contains(businessDomain)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "当前角色无权操作该业务域: " + businessDomain);
        }
    }

    private void authorizeTarget(TenantContext ctx, UUID failedTaskId) {
        FailedTask target = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "失败任务不存在或不属于当前 Tenant"));
        validateDomainAccess(target.getBusinessDomain());
    }

    private FailedTaskConflictException conflict(TenantContext ctx, UUID failedTaskId,
                                                  String code, String message) {
        FailedTask current = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "失败任务不存在或不属于当前 Tenant"));
        return new FailedTaskConflictException(code, message, FailedTaskQueryService.toResponse(current));
    }
}
