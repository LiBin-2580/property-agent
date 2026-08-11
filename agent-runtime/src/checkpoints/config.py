"""Checkpoint 持久化配置（占位）。

ADR-009：LangGraph Checkpoint 位于独立 agent_runtime 数据库，只描述编排进度，
不是业务事实。M1 空图阶段不启用持久化（内存运行）；M4 起使用
langgraph-checkpoint-postgres 接入 agent_runtime 库。
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class CheckpointConfig:
    """Checkpoint 配置（M1 占位，enabled 恒为 False）。"""

    enabled: bool = False
    dsn: str | None = None
    # 注意：M4 启用时 dsn 指向 agent_runtime 库，不得指向 property_app 业务库；
    # 线程数、轮询间隔等参数在 M4 联调时冻结。
