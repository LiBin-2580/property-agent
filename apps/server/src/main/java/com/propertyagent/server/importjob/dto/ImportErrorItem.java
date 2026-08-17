package com.propertyagent.server.importjob.dto;

/**
 * 逐行错误项（契约 ImportErrorItem，FR-ADM-009）。
 *
 * <p>code 取值：REQUIRED_FIELD / INVALID_PHONE / INVALID_AREA / INVALID_FORMAT /
 * NO_BUILDING / DUPLICATE_UNIT / DUPLICATE_ACCOUNT / DUPLICATE_BUILDING_CODE /
 * TEMPLATE_VERSION_UNSUPPORTED（契约"如"示例 + spec 假设扩展）。</p>
 */
public record ImportErrorItem(int rowNumber, String field, String code,
                              String message, String suggestion) {
}