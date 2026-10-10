package com.propertyagent.server.identity.api;

import java.util.UUID;

/**
 * 员工新建客服会话的业主资格持锁端口。
 *
 * <p>必须在调用方写事务中执行；只在显式 Tenant/Community 条件下锁定 ACTIVE
 * OwnerAccount，直到外层创建事务提交或回滚。</p>
 */
public interface StaffConversationOwnerEligibilityPort {

    /** ACTIVE 且属于指定 Tenant/Community 时持有共享行锁并返回 true。 */
    boolean lockActiveOwner(UUID tenantId, UUID communityId, UUID ownerAccountId);
}
