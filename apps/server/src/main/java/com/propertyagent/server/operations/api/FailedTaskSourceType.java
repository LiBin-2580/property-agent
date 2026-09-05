package com.propertyagent.server.operations.api;

/**
 * 失败任务来源类型（M8-3a 来源 SPI 冻结）。
 *
 * <p>AGENT_RUN：Agent Run 最终失败，由 agentbridge 提供查询/重试/回写。
 * WORKFLOW_TASK：Workflow Task 达到最大尝试，由 workflow 提供查询/重试/回写。</p>
 */
public enum FailedTaskSourceType {
    AGENT_RUN,
    WORKFLOW_TASK
}
