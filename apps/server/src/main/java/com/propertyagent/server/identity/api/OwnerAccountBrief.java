package com.propertyagent.server.identity.api;

import java.util.UUID;

/**
 * 业主账号只读摘要（identity 公开查询 DTO，供 property 模块组装绑定响应，System Design §5.2 规则 1）。
 *
 * <p>只暴露标识与展示字段，不含密码类字段（NFR-SEC-003）；
 * contactName 由 identity 侧 JOIN owner_contact 提供（P003-M2-2：
 * ownerName/contactName 均经 identity 公开服务返回，property 不直查 owner_account 表）。</p>
 */
public record OwnerAccountBrief(
        UUID accountId,
        UUID contactId,
        String contactName,
        String phone,
        String status) {
}