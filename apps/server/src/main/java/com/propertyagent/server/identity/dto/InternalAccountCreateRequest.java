package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建内部账号请求（契约 InternalAccountCreateRequest）。
 *
 * <p>初始密码由管理员设置（FR-ADM-001）；roles 限 ROLE-001~004（应用层校验，BR-007）。</p>
 */
public record InternalAccountCreateRequest(
        @NotBlank @Size(max = 64) String username,
        @NotBlank @Size(max = 64) String displayName,
        @NotBlank @Size(min = 8, max = 128) String password,
        @Pattern(regexp = "^1[3-9]\\d{9}$") String phone,
        @NotEmpty List<String> roles) {
}