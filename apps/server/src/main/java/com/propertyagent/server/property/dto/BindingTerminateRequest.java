package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 结束绑定请求（契约 BindingTerminateRequest，FR-ADM-010）。
 *
 * <p>通过失效日期结束，不物理删除、保留历史（Domain Model §8）。</p>
 */
public record BindingTerminateRequest(
        @NotNull LocalDate effectiveTo,
        @Size(max = 256) String reason) {
}