package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 更新内部账号请求（契约 InternalAccountUpdateRequest）。
 *
 * <p>displayName 必填；roles 不传 = 不修改角色，传 = 差量替换有效分配（实现注记 4）；
 * version 可选乐观锁（契约：也可用 If-Match）。</p>
 */
public record InternalAccountUpdateRequest(
        @NotBlank @Size(max = 64) String displayName,
        List<String> roles,
        String version) {
}