"""Checkpoint 状态 TypedDict（审查修订第 2 条）。

仅放图进度、当前 Subgraph、工具结果引用、审批恢复元数据和观测摘要；
禁止放入完整业务实体或数据库连接。
"""

from __future__ import annotations

from typing import TypedDict


class RuntimeState(TypedDict, total=False):
    """LangGraph Checkpoint 中持久化的 Runtime 状态。

    审查修订第 2 条：显式包含 resume 的四个待校验字段。
    """

    # 图编排进度
    current_node: str
    current_subgraph: str
    step_count: int

    # 工具结果引用（不存完整业务实体）
    last_tool_name: str
    last_tool_outcome: str

    # 审批恢复元数据（审查修订第 2 条：与 AgentRunResumeRequest 一一对应）
    pending_approval_request_id: str
    pending_action_type: str
    pending_target_id: str
    pending_target_version: str

    # 观测摘要
    total_input_tokens: int
    total_output_tokens: int
    model_call_count: int
    prompt_version: str
    schema_version: str

    # 版本
    state_version: int


# Checkpoint 元数据键（用于 PostgresSaver 的 metadata dict）
METADATA_KEY_PAYLOAD_HASH = "payload_hash"
METADATA_KEY_STATUS = "status"
METADATA_KEY_CREATED_AT = "created_at"
METADATA_KEY_UPDATED_AT = "updated_at"
METADATA_KEY_AGENT_TYPE = "agent_type"
METADATA_KEY_TENANT_ID = "tenant_id"
METADATA_KEY_COMMUNITY_ID = "community_id"


class RunMetadata(TypedDict, total=False):
    """Run metadata，持久化到 Checkpoint metadata dict。

    P006-M4-4b 前置：进程重启后从 Checkpoint metadata 重建进程内缓存。
    """

    agent_run_id: str
    agent_type: str
    tenant_id: str
    community_id: str
    status: str
    payload_hash: str
    thread_id: str
    created_at: str
    updated_at: str


# Run metadata 在 CheckpointMetadata 中的键
RUN_METADATA_KEY = "run_metadata"
