package com.propertyagent.server.importjob.dto;

import java.util.List;

/**
 * 逐行错误分页响应（契约 ImportErrorPage，FR-ADM-009）。
 */
public record ImportErrorPage(long offset, long limit, long total, List<ImportErrorItem> items) {
}