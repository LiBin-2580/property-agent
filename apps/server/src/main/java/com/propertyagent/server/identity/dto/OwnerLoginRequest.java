package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 业主登录请求（契约 OwnerLoginRequest，PAGE-AUTH-002）。
 *
 * <p>phone 为登录标识（Tenant 内唯一，FR-ADM-006），格式校验与联系人/账号一致；
 * password 仅限长限制（明文规则由运维侧约定，与 InternalLoginRequest 同风格）。</p>
 */
public record OwnerLoginRequest(
        @NotBlank
        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不正确")
        String phone,
        @NotBlank
        @Size(max = 128)
        String password) {
}
