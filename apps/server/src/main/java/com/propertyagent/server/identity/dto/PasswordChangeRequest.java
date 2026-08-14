package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 本人修改密码请求（契约 PasswordChangeRequest）。
 */
public record PasswordChangeRequest(
        @NotBlank @Size(max = 128) String oldPassword,
        @NotBlank @Size(min = 8, max = 128) String newPassword) {
}