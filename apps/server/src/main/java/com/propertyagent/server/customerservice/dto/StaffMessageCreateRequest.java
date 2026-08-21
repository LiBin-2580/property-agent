package com.propertyagent.server.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 客服发送消息请求（契约 StaffMessageCreateRequest）。
 *
 * <p>channel 为客服补录消息渠道，必填（OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER）；
 * attachmentIds M3 恒空（字段保留，M4+ 接线）。</p>
 */
public record StaffMessageCreateRequest(
        @NotBlank @Size(min = 1, max = 4000) String content,
        @NotBlank @Pattern(regexp = "OWNER_WEB|PHONE|WECHAT|OFFLINE|OTHER") String channel,
        List<UUID> attachmentIds) {
}