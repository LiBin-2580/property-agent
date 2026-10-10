package com.propertyagent.server.property.api;

import java.util.UUID;

/**
 * 员工新建客服会话的当前房屋绑定资格持锁端口。
 *
 * <p>仅在请求显式关联房屋时调用。先锁定双域 PropertyUnit，再锁定该业主的当前
 * PropertyOwnerBinding；锁保持到 customerservice 外层事务结束。</p>
 */
public interface StaffConversationPropertyEligibilityPort {

    /** 指定房屋属于当前双域且存在该业主的有效绑定时持锁并返回 true。 */
    boolean lockCurrentOwnerBinding(UUID tenantId, UUID communityId, UUID ownerAccountId, UUID unitId);
}
