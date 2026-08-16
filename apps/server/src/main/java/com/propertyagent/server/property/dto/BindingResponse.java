package com.propertyagent.server.property.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * 绑定关系响应（契约 BindingResponse，FR-ADM-010，AC-028）。
 *
 * <p>含历史关系与主要缴费责任人标识；version 为契约 string 类型（乐观锁）。</p>
 */
public record BindingResponse(
        UUID id,
        UUID unitId,
        String unitName,
        UUID ownerAccountId,
        String ownerName,
        Boolean isPrimaryPayer,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String version) {
}