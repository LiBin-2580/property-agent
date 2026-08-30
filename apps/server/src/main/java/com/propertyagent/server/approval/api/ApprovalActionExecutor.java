package com.propertyagent.server.approval.api;

/** 执行审批动作的跨聚合端口；实现位于 workflow。 */
public interface ApprovalActionExecutor {
    String actionType();
    void validate(ApprovalActionContext context);
    void execute(ApprovalActionContext context);
}
