package com.propertyagent.server.importjob.dto;

/**
 * 固定模板单列映射状态（契约 ImportMappingPreviewColumn，AC-046）。
 *
 * <p>只暴露服务端预期列与是否匹配，不回显用户原始表头或单元格内容。</p>
 */
public record ImportMappingPreviewColumn(
        int index,
        String expectedHeader,
        boolean matched) {
}
