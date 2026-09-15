package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 缴费承诺应用服务（M7-3）。
 *
 * <p>状态机：RECORDED → DUE → FULFILLED | BROKEN | CANCELLED。
 * 承诺不修改 Bill 余额（BR-015），只有真实 Payment 使承诺 FULFILLED。</p>
 */
@Service
public class PaymentPromiseApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentPromiseApplicationService.class);
    private static final java.time.ZoneId SHANGHAI = java.time.ZoneId.of("Asia/Shanghai");

    private final PaymentPromiseRepository promiseRepository;
    private final CollectionBillingQueryService billingQuery;
    private final CollectionTaskRepository taskRepository;
    private final WorkItemService workItemService;

    public PaymentPromiseApplicationService(PaymentPromiseRepository promiseRepository,
                                             CollectionBillingQueryService billingQuery,
                                             CollectionTaskRepository taskRepository,
                                             WorkItemService workItemService) {
        this.promiseRepository = promiseRepository;
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.workItemService = workItemService;
    }

    // ── 查询 ──

    @Transactional(readOnly = true)
    public CollectionDtos.PaymentPromisePage listPromises(UUID tenantId, String status, long offset, int limit) {
        String effectiveStatus = status != null ? status : PaymentPromise.STATUS_RECORDED;
        long total = promiseRepository.countByStatus(tenantId, effectiveStatus);
        List<CollectionDtos.PaymentPromiseResponse> items = promiseRepository
                .findByStatus(tenantId, effectiveStatus, offset, limit).stream()
                .map(p -> new CollectionDtos.PaymentPromiseResponse(
                        p.getId(), p.getBillId(), null, null, null,
                        p.getPromisedDate(), p.getAmount(), p.getSourceMessageId(),
                        p.getStatus(), p.getFollowUpTaskId(), p.getCreatedAt()))
                .toList();
        return new CollectionDtos.PaymentPromisePage(offset, limit, total, items);
    }

    @Transactional(readOnly = true)
    public CollectionDtos.OwnerPaymentPromisePage listOwnerPromises(UUID tenantId, UUID ownerAccountId,
                                                                     long offset, int limit) {
        long total = promiseRepository.countByOwnerAccountId(tenantId, ownerAccountId);
        List<CollectionDtos.OwnerPaymentPromiseResponse> items = promiseRepository
                .findByOwnerAccountId(tenantId, ownerAccountId, offset, limit).stream()
                .map(p -> new CollectionDtos.OwnerPaymentPromiseResponse(
                        p.getId(), p.getBillId(), p.getPromisedDate(),
                        p.getAmount(), p.getStatus(), p.getFollowUpTaskId()))
                .toList();
        return new CollectionDtos.OwnerPaymentPromisePage(offset, limit, total, items);
    }

    // ── 命令 ──

    /**
     * 创建缴费承诺。
     *
     * <p>验证：账单存在且属于租户、承诺日期在未来、金额 > 0。
     * 同 unit+bill 的活跃承诺由 DB 唯一约束保证，冲突抛 409。</p>
     */
    @Transactional
    public CollectionDtos.PaymentPromiseResponse createPromise(UUID tenantId, UUID communityId,
                                                                UUID billId, UUID unitId,
                                                                UUID ownerAccountId,
                                                                LocalDate promisedDate,
                                                                BigDecimal amount,
                                                                UUID sourceMessageId) {
        // 验证账单存在且属于租户
        var billInfo = billingQuery.findBillForCollection(tenantId, billId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账单不存在"));

        // unitId 只能作为调用方一致性断言，最终值始终取账单可信上下文。
        if (unitId != null && !unitId.equals(billInfo.unitId())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "承诺房屋与账单房屋不一致");
        }
        UUID effectiveUnitId = billInfo.unitId();

        // 查找关联的催缴任务（用于推导 ownerAccountId 和 taskId）
        var activeTask = taskRepository.findActiveByBillId(tenantId, billId);
        UUID taskId = activeTask.map(CollectionTask::getId).orElse(null);

        // ownerAccountId：优先显式传入，其次账单，最后催缴任务
        UUID effectiveOwnerId = ownerAccountId;
        if (effectiveOwnerId == null) {
            effectiveOwnerId = billInfo.ownerAccountId();
        }
        if (effectiveOwnerId == null) {
            effectiveOwnerId = activeTask.map(CollectionTask::getOwnerAccountId).orElse(null);
        }

        // 验证承诺日期允许今天及未来（OpenAPI 无"必须未来"限制）
        if (promisedDate == null) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "承诺日期不能为空");
        }
        LocalDate today = LocalDate.now(SHANGHAI);
        if (promisedDate.isBefore(today)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "承诺日期不能早于今天");
        }

        // 金额可空（OpenAPI 允许只承诺日期），保持 null
        BigDecimal effectiveAmount = amount;
        if (effectiveAmount != null && effectiveAmount.compareTo(BigDecimal.ZERO) <= 0) {
            effectiveAmount = null;
        }
        if (effectiveAmount != null && effectiveAmount.compareTo(billInfo.unpaidAmount()) > 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "承诺金额不能超过账单未缴余额");
        }

        PaymentPromise promise = new PaymentPromise();
        promise.setId(UUID.randomUUID());
        promise.setTenantId(tenantId);
        promise.setCommunityId(communityId);
        promise.setTaskId(taskId);
        promise.setBillId(billId);
        promise.setUnitId(effectiveUnitId);
        promise.setOwnerAccountId(effectiveOwnerId);
        promise.setSourceMessageId(sourceMessageId);
        promise.setPromisedDate(promisedDate);
        promise.setAmount(effectiveAmount);
        promise.setStatus(PaymentPromise.STATUS_RECORDED);
        promise.setCreatedAt(Instant.now());
        promise.setUpdatedAt(Instant.now());

        try {
            promiseRepository.insert(promise);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw new BusinessException("DUPLICATE_PROMISE", HttpStatus.CONFLICT,
                    "该账单已有活跃的缴费承诺");
        }

        log.info("创建缴费承诺 promiseId={} billId={} promisedDate={} amount={}",
                promise.getId(), billId, promisedDate, effectiveAmount);

        return new CollectionDtos.PaymentPromiseResponse(
                promise.getId(), promise.getBillId(), billInfo.billNo(), null, null,
                promise.getPromisedDate(), promise.getAmount(), promise.getSourceMessageId(),
                promise.getStatus(), promise.getFollowUpTaskId(), promise.getCreatedAt());
    }

    /**
     * 将到期未付的承诺从 RECORDED → DUE，创建跟进工单。
     * 由定时扫描调用。
     */
    @Transactional
    public void transitionDuePromises() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            log.warn("transitionDuePromises 无租户上下文，跳过");
            return;
        }

        UUID tenantId = ctx.tenantId();
        List<PaymentPromise> overdue = promiseRepository.findOverduePromises(tenantId);
        LocalDate today = LocalDate.now(SHANGHAI);

        for (PaymentPromise candidate : overdue) {
            PaymentPromise promise = promiseRepository.findByIdForUpdate(tenantId, candidate.getId())
                    .orElse(null);
            if (promise == null) {
                continue;
            }
            if (!PaymentPromise.STATUS_RECORDED.equals(promise.getStatus())) {
                continue;
            }
            if (promise.getPromisedDate() == null || !promise.getPromisedDate().isBefore(today)) {
                continue;
            }

            promise.setStatus(PaymentPromise.STATUS_DUE);
            promise.setUpdatedAt(Instant.now());

            // 稳定 businessKey + createWorkItemIfAbsent 防重
            String bizKey = "promise-due:" + tenantId + ":" + promise.getId();
            String summary = String.format("缴费承诺已到期未付 promiseId=%s billId=%s 金额=%s 承诺日期=%s",
                    promise.getId(), promise.getBillId(), promise.getAmount(), promise.getPromisedDate());
            UUID workItemId = workItemService.createWorkItemIfAbsent(
                    tenantId, promise.getCommunityId(), "COLLECTION",
                    promise.getId(), summary, null, bizKey);
            promise.setFollowUpTaskId(workItemId);
            if (promiseRepository.update(promise) != 1) {
                throw new IllegalStateException("承诺到期状态更新失败 promiseId=" + promise.getId());
            }

            log.info("承诺到期转为 DUE promiseId={} followUpTaskId={}", promise.getId(), promise.getFollowUpTaskId());
        }
    }

    /**
     * 标记承诺已兑现（DUE/RECORDED → FULFILLED）。
     * 由 Payment 事件触发。
     */
    @Transactional
    public void markFulfilled(UUID tenantId, UUID promiseId) {
        PaymentPromise promise = promiseRepository.findByIdForUpdate(tenantId, promiseId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "缴费承诺不存在"));

        if (!FULFILLABLE_STATUSES.contains(promise.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "承诺当前状态不可标记为已兑现");
        }

        promise.setStatus(PaymentPromise.STATUS_FULFILLED);
        promise.setUpdatedAt(Instant.now());
        if (promiseRepository.update(promise) != 1) {
            throw new IllegalStateException("承诺兑现状态更新失败 promiseId=" + promise.getId());
        }
        completeFollowUpWorkItem(promise);
        log.info("承诺已兑现 promiseId={}", promiseId);
    }

    /**
     * 标记承诺违约（DUE → BROKEN），创建跟进工单。
     * 承诺日期过后仍未缴费时调用。
     */
    @Transactional
    public void markBroken(UUID tenantId, UUID promiseId) {
        PaymentPromise promise = promiseRepository.findById(tenantId, promiseId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "缴费承诺不存在"));

        if (!PaymentPromise.STATUS_DUE.equals(promise.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "承诺当前状态不可标记为违约");
        }

        promise.setStatus(PaymentPromise.STATUS_BROKEN);
        promise.setUpdatedAt(Instant.now());

        // 稳定 businessKey + createWorkItemIfAbsent 防重
        String bizKey = "promise-broken:" + tenantId + ":" + promise.getId();
        String summary = String.format("缴费承诺违约 promiseId=%s billId=%s 金额=%s 承诺日期=%s",
                promise.getId(), promise.getBillId(), promise.getAmount(), promise.getPromisedDate());
        UUID workItemId = workItemService.createWorkItemIfAbsent(
                tenantId, promise.getCommunityId(), "COLLECTION",
                promise.getId(), summary, null, bizKey);
        promise.setFollowUpTaskId(workItemId);
        promiseRepository.update(promise);
        log.info("承诺已违约 promiseId={} followUpTaskId={}", promiseId, promise.getFollowUpTaskId());
    }

    /**
     * 取消承诺（任意状态 → CANCELLED）。
     */
    @Transactional
    public void cancelPromise(UUID tenantId, UUID promiseId, String reason) {
        PaymentPromise promise = promiseRepository.findById(tenantId, promiseId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "缴费承诺不存在"));

        if (PaymentPromise.STATUS_FULFILLED.equals(promise.getStatus())
                || PaymentPromise.STATUS_CANCELLED.equals(promise.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "已兑现或已取消的承诺不可再取消");
        }

        promise.setStatus(PaymentPromise.STATUS_CANCELLED);
        promise.setUpdatedAt(Instant.now());
        promiseRepository.update(promise);
        log.info("承诺已取消 promiseId={} reason={}", promiseId, reason);
    }

    /**
     * 按 billId 履行所有活跃承诺（Payment 事件调用）。
     */
    @Transactional
    public void fulfillPromisesByBillId(UUID tenantId, UUID billId) {
        List<PaymentPromise> activePromises = promiseRepository.findActiveByBillId(tenantId, billId);
        for (PaymentPromise candidate : activePromises) {
            PaymentPromise promise = promiseRepository.findByIdForUpdate(tenantId, candidate.getId())
                    .orElse(null);
            if (promise == null) {
                continue;
            }
            if (PaymentPromise.STATUS_RECORDED.equals(promise.getStatus())
                    || PaymentPromise.STATUS_DUE.equals(promise.getStatus())) {
                promise.setStatus(PaymentPromise.STATUS_FULFILLED);
                promise.setUpdatedAt(Instant.now());
                if (promiseRepository.update(promise) != 1) {
                    throw new IllegalStateException("承诺兑现状态更新失败 promiseId=" + promise.getId());
                }
                completeFollowUpWorkItem(promise);
                log.info("账单缴清，承诺已兑现 promiseId={}", promise.getId());
            }
        }
    }

    private void completeFollowUpWorkItem(PaymentPromise promise) {
        if (promise.getFollowUpTaskId() != null) {
            workItemService.completeIfActive(
                    promise.getTenantId(), promise.getFollowUpTaskId(), "关联账单已缴清");
        }
    }

    // 需要导入 Set
    private static final java.util.Set<String> FULFILLABLE_STATUSES = java.util.Set.of(
            PaymentPromise.STATUS_RECORDED, PaymentPromise.STATUS_DUE);
}
