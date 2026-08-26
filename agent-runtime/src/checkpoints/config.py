"""Checkpoint 持久化配置。

ADR-009：LangGraph Checkpoint 位于独立 agent_runtime 数据库，只描述编排进度，
不是业务事实。M4 起使用 langgraph-checkpoint-postgres 接入 agent_runtime 库。
禁止指向 property_app 业务库。
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class CheckpointConfig:
    """Checkpoint 配置。"""

    enabled: bool = True
    dsn: str = ""
    min_pool_size: int = 1
    max_pool_size: int = 5
    setup_timeout_seconds: float = 10.0

    def validate(self) -> None:
        """校验配置合法性。"""
        if self.enabled and not self.dsn:
            raise ValueError("Checkpoint 启用时 DSN 不能为空")
        if "property_app" in self.dsn:
            raise ValueError("Checkpoint DSN 不能指向 property_app 业务库")
