package com.propertyagent.server.property.dto;

import java.util.UUID;

/**
 * 楼栋响应（契约 BuildingResponse，FR-ADM-004）。
 *
 * <p>契约无 version 字段（P003-M2-2 假设 8，不带乐观锁）。</p>
 */
public record BuildingResponse(
        UUID id,
        String name,
        String code) {
}