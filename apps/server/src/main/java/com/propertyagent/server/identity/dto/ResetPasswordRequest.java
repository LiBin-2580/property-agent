package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理员重置密码请求（契约 ResetPasswordRequest）。
 */
public record ResetPasswordRequest(
        @NotBlank @Size(min = 8, max = 128) String newPassword) {
}