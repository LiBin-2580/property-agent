package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * 缴费承诺应用服务（FR-COL-005，BR-015）。
 */
@Service
public class PaymentPromiseApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentPromiseApplicationService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final PaymentPromiseRepository promiseRepository;

    public PaymentPromiseApplicationService(PaymentPromiseRepository promiseRepository) {
        this.promiseRepository = promiseRepository;
    }

    @Transactional
    public PaymentPromise recordPromise(UUID tenantId, UUID communityId,
                                         UUID ownerAccountId, UUID collectionTaskId,
                                         UUID billId, LocalDate promisedDate,
                                         BigDecimal amount, UUID sourceMessageId) {
        PaymentPromise promise = new PaymentPromise();
        promise.setId(UUID.randomUUID());
        promise.setTenantId(tenantId);
        promise.setCommunityId(communityId);
        promise.setCollectionTaskId(collectionTaskId);
        promise.setBillId(billId);
        promise.setOwnerAccountId(ownerAccountId);
        promise.setPromisedDate(promisedDate);
        promise.setAmount(amount);
        promise.setSourceMessageId(sourceMessageId);
        promise.setStatus(PaymentPromise.STATUS_RECORDED);
        promise.setVersion(1L);
        promise.setCreatedAt(Instant.now());
        promise.setUpdatedAt(Instant.now());
        promiseRepository.insert(promise);
        log.info("记录缴费承诺 promiseId={} tenantId={} promisedDate={}", promise.getId(), tenantId, promisedDate);
        return promise;
    }

    @Transactional(readOnly = true)
    public CollectionDtos.PaymentPromisePage listPromises(UUID tenantId, String status,
                                                          long offset, int limit) {
        String effectiveStatus = status != null ? status : PaymentPromise.STATUS_RECORDED;
        List<PaymentPromise> promises = promiseRepository.findByStatus(tenantId, effectiveStatus, offset, limit);
        long total = promiseRepository.countByStatus(tenantId, effectiveStatus);
        List<CollectionDtos.PaymentPromiseResponse> items = promises.stream()
                .map(p -> new CollectionDtos.PaymentPromiseResponse(
                        p.getId(), p.getBillId(), null, null, null,
                        p.getPromisedDate(), p.getAmount(), p.getSourceMessageId(),
                        p.getStatus(), p.getFollowUpTaskId(), p.getCreatedAt()))
                .toList();
        return new CollectionDtos.PaymentPromisePage(offset, limit, total, items);
    }

    @Transactional(readOnly = true)
    public CollectionDtos.OwnerPaymentPromisePage listOwnerPromises(UUID tenantId,
                                                                     UUID ownerAccountId,
                                                                     long offset, int limit) {
        List<PaymentPromise> promises = promiseRepository.findByOwnerAccountId(tenantId, ownerAccountId, offset, limit);
        long total = promiseRepository.countByOwnerAccountId(tenantId, ownerAccountId);
        List<CollectionDtos.OwnerPaymentPromiseResponse> items = promises.stream()
                .map(p -> new CollectionDtos.OwnerPaymentPromiseResponse(
                        p.getId(), p.getBillId(), p.getPromisedDate(),
                        p.getAmount(), p.getStatus(), p.getFollowUpTaskId()))
                .toList();
        return new CollectionDtos.OwnerPaymentPromisePage(offset, limit, total, items);
    }

    @Transactional
    public int markDuePromises(UUID tenantId) {
        LocalDate today = LocalDate.now(SHANGHAI);
        List<PaymentPromise> duePromises = promiseRepository.findDuePromises(tenantId, today);
        int marked = 0;
        for (PaymentPromise promise : duePromises) {
            promise.setStatus(PaymentPromise.STATUS_DUE);
            promise.setUpdatedAt(Instant.now());
            promiseRepository.update(promise);
            marked++;
        }
        return marked;
    }

    @Transactional
    public void fulfillPromise(UUID tenantId, UUID billId) {
        List<PaymentPromise> promises = promiseRepository.findByStatus(tenantId, PaymentPromise.STATUS_RECORDED, 0, 100);
        promises.addAll(promiseRepository.findByStatus(tenantId, PaymentPromise.STATUS_DUE, 0, 100));
        for (PaymentPromise promise : promises) {
            if (billId.equals(promise.getBillId())) {
                promise.setStatus(PaymentPromise.STATUS_FULFILLED);
                promise.setFulfilledAt(Instant.now());
                promise.setUpdatedAt(Instant.now());
                promiseRepository.update(promise);
                log.info("承诺已兑现 promiseId={} billId={}", promise.getId(), billId);
            }
        }
    }
}
