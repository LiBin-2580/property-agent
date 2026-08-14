package com.propertyagent.server.identity.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 内部账号响应（契约 InternalAccountResponse）。
 *
 * <p>默认不返回密码类字段（FR-ADM-002）；version 为契约 string 类型（乐观锁）。</p>
 */
public record InternalAccountResponse(
        UUID id,
        String username,
        String displayName,
        String phone,
        String status,
        List<String> roles,
        Instant createdAt,
        String version) {
}