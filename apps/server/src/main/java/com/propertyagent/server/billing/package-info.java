package com.propertyagent.server.billing;

/**
 * 收费标准、账单、缴费、分配和更正（System Design §5.1 模块）。
 *
 * <p>M3 建立客服账单摘要与 V11 最小 bill 表；M6（P005）扩展收费标准、
 * 批量预览确认、账单查询、缴费分配、冲销更正、取消、欠费统计与业主账单。
 * billing 依赖 property 只读能力（ConversationUnitQueryService、BillingPropertyQueryService），
 * 符合 System Design §5.2 模块边界。</p>
 */
