package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 更新业主账号请求（契约 OwnerAccountUpdateRequest，FR-ADM-006）。
 *
 * <p>仅 phone 可改（登录标识变更，Tenant 内唯一，409 DUPLICATE_KEY）；
 * 客户端不提交版本字段，服务端通过实体 @Version 检测并发并返回 VERSION_CONFLICT。</p>
 */
public record OwnerAccountUpdateRequest(
        @NotBlank
        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不正确")
        String phone) {
}
