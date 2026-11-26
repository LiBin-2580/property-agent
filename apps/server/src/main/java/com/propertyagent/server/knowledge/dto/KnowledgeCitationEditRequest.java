package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * 原地修正来源引用（P018 §6.3 解阻路径①）：仅允许修改既有引用的摘录/定位，
 * 来源类型与 sourceRefId 保持不变；提交列表可删除无效引用。
 */
public record KnowledgeCitationEditRequest(
        @NotNull UUID id,
        @NotBlank @Size(max = 2_000) String quote,
        @Size(max = 300) String locator
) {
}
