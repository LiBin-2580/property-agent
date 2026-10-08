package com.propertyagent.server.importjob.dto;

import java.util.List;

/**
 * 导入模板映射预检响应（契约 ImportMappingPreviewResponse，FR-ADM-007/AC-046）。
 *
 * <p>固定返回 8 个预期列及匹配状态；{@code issues} 为稳定问题码
 * （{@code TEMPLATE_VERSION_UNSUPPORTED} / {@code HEADERS_MISMATCH}）。
 * 不含原始表头、数据行或文件内容。</p>
 */
public record ImportMappingPreviewResponse(
        boolean supported,
        String templateVersion,
        List<ImportMappingPreviewColumn> columns,
        List<String> issues) {
}
