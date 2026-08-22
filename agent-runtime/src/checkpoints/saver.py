"""PostgresSaver 工厂与幂等 setup（步骤 4）。

审查修订第 6 条：Checkpoint 依赖 uv add 时机在步骤 1 已确认。
本模块只创建 Saver、幂等建表和连接管理；不读写 property_app。
"""

from __future__ import annotations

import logging
from typing import Protocol

from langgraph.checkpoint.postgres import PostgresSaver

from checkpoints.config import CheckpointConfig

logger = logging.getLogger("checkpoints.saver")


class CheckpointSaverProtocol(Protocol):
    """Checkpoint Saver 最小协议（供单元测试替换）。"""

    def setup(self) -> None: ...


class CheckpointManager:
    """Checkpoint 连接管理器。

    - 幂等 setup（重复执行不报错、不删已有 checkpoint）
    - lifespan 管理连接池，退出时释放
    - 暴露 PostgresSaver 实例供 LangGraph 使用
    """

    def __init__(self, config: CheckpointConfig) -> None:
        config.validate()
        self._config = config
        self._saver: PostgresSaver | None = None

    def get_saver(self) -> PostgresSaver:
        """获取 PostgresSaver 实例。"""
        if self._saver is None:
            raise RuntimeError("CheckpointManager 未初始化，请先调用 setup()")
        return self._saver

    def setup(self) -> None:
        """幂等 setup：创建 PostgresSaver 并建表。

        重复执行不报"已存在"错误，不删除已有 checkpoint。
        PostgresSaver.from_conn_string 返回 context manager，
        需要 __enter__() 获取实际实例。
        """
        if self._saver is not None:
            logger.info("checkpoint_already_initialized")
            return

        logger.info(
            "checkpoint_setup_start dsn_present=%s",
            bool(self._config.dsn),
        )
        ctx = PostgresSaver.from_conn_string(self._config.dsn)
        self._saver = ctx.__enter__()
        # setup() 是幂等的（CREATE TABLE IF NOT EXISTS）
        self._saver.setup()
        logger.info("checkpoint_setup_done")

    def close(self) -> None:
        """释放连接资源。"""
        self._saver = None
        logger.info("checkpoint_closed")
