package com.propertyagent.server.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 客服接管请求（契约 TakeoverRequest，FR-CS-008）。
 *
 * <p>reason 必填 1—500 字（契约 minLength 1 / maxLength 500），
 * 写入 conversation_control_event.reason 作为接管原因。</p>
 */
public record TakeoverRequest(
        @NotBlank @Size(min = 1, max = 500) String reason) {
}
