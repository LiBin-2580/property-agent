package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 编辑知识条目请求（契约 KnowledgeArticleUpdateRequest，FR-CS-001）。
 *
 * <p>契约无 version 字段：按契约实现，不做客户端版本校验（与 P003-M2-4
 * updateOwnerAccount 同哲学，登记为观察）；服务端乐观锁仍生效（updateById
 * 带读取时 version 条件，并发窗口冲突 409 VERSION_CONFLICT 为防御性兜底）。</p>
 */
public record KnowledgeArticleUpdateRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        @Size(max = 64) String category) {
}