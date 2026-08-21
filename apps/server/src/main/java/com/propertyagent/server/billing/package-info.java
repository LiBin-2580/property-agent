package com.propertyagent.server.billing;

/**
 * 收费标准、账单、缴费、分配和更正（System Design §5.1 模块）。
 *
 * <p>M3 阶段仅实现客服账单摘要（FR-CS-010、AC-031、TEST-SEC-010）：
 * getCustomerServiceBillSummary 端点与字段级授权（白名单裁剪）；
 * Migration V11 建立最小 bill 表（决策 1，M6 扩展收费完整能力）。
 * billing 依赖 property 只读能力（ConversationUnitQueryService），
 * 符合 System Design §5.2 模块边界。</p>
 */
