package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 缴费承诺应用服务（M7-3）。
 */
@Service
public class PaymentPromiseApplicationService {

    private final PaymentPromiseRepository promiseRepository;

    public PaymentPromiseApplicationService(PaymentPromiseRepository promiseRepository) {
        this.promiseRepository = promiseRepository;
    }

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
}
