"""Checkpoint 持久化配置。

ADR-009：LangGraph Checkpoint 位于独立 agent_runtime 数据库，只描述编排进度，
不是业务事实。M4 起使用 langgraph-checkpoint-postgres 接入 agent_runtime 库。
禁止指向 property_app 业务库。
"""

from __future__ import annotations

from dataclasses import dataclass
from urllib.parse import urlparse


@dataclass(frozen=True)
class CheckpointConfig:
    """Checkpoint 配置。"""

    enabled: bool = True
    dsn: str = ""
    migration_dsn: str = ""
    runtime_role: str = "agent_role"
    min_pool_size: int = 1
    max_pool_size: int = 5
    setup_timeout_seconds: float = 10.0

    def validate(self) -> None:
        """校验配置合法性。"""
        if self.enabled and not self.dsn:
            raise ValueError("Checkpoint 启用时 DSN 不能为空")
        if "property_app" in self.dsn:
            raise ValueError("Checkpoint DSN 不能指向 property_app 业务库")
        if self.migration_dsn and "property_app" in self.migration_dsn:
            raise ValueError("Checkpoint Migration DSN 不能指向 property_app 业务库")
        if not self.runtime_role:
            raise ValueError("Checkpoint 运行角色不能为空")
        runtime_url = urlparse(self.dsn)
        if runtime_url.username == "agent_role" and not self.migration_dsn:
            raise ValueError("agent_role 运行连接必须配置独立 Checkpoint Migration DSN")
        if self.migration_dsn:
            migration_url = urlparse(self.migration_dsn)
            if runtime_url.path != "/agent_runtime" or migration_url.path != "/agent_runtime":
                raise ValueError("Checkpoint 连接必须指向 agent_runtime 数据库")
            if runtime_url.username != self.runtime_role:
                raise ValueError("Checkpoint 运行 DSN 与运行角色不一致")
