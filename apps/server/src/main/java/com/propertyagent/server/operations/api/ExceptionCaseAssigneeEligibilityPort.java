package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 转派目标资格只读查询（P016-B02-C05）。
 *
 * <p>判定某内部账号在当前 Tenant/Community 下是否可被指派为处理人。由 identity 实现，
 * operations 只声明端口，保持模块单向依赖。</p>
 */
public interface ExceptionCaseAssigneeEligibilityPort {

    /** ELIGIBLE：同社区 ACTIVE 且具 ROLE-001；INELIGIBLE：同社区可见但不合格；UNKNOWN：未知或跨域。 */
    AssigneeStatus evaluate(UUID tenantId, UUID communityId, UUID actorId);

    enum AssigneeStatus {
        ELIGIBLE,
        INELIGIBLE,
        UNKNOWN
    }
}
