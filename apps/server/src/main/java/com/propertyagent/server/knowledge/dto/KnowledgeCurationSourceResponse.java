package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 待编译知识来源上传结果（契约 KnowledgeCurationSourceResponse，P018）。
 *
 * <p>仅返回来源文档标识与有界统计，不含文件名、正文或对象键。</p>
 */
public record KnowledgeCurationSourceResponse(
        UUID sourceDocumentId,
        String sourceFormat,
        int charCount,
        Instant originalExpiresAt,
        Instant createdAt
) {
}
