"""PostgresSaver 工厂与幂等 setup（步骤 4）。

审查修订第 6 条：Checkpoint 依赖 uv add 时机在步骤 1 已确认。
本模块只创建 Saver、幂等建表和连接管理；不读写 property_app。

P006-M4-4b 前置：新增 Run metadata 读写能力，支持进程重启恢复。
"""

from __future__ import annotations

import logging
from typing import Any, Protocol

from langgraph.checkpoint.postgres import PostgresSaver

from checkpoints.config import CheckpointConfig
from checkpoints.runtime_state import RUN_METADATA_KEY, RunMetadata

logger = logging.getLogger("checkpoints.saver")


class CheckpointSaverProtocol(Protocol):
    """Checkpoint Saver 最小协议（供单元测试替换）。"""

    def setup(self) -> None: ...


class CheckpointManager:
    """Checkpoint 连接管理器。

    - 幂等 setup（重复执行不报错、不删已有 checkpoint）
    - lifespan 管理连接池，退出时释放
    - 暴露 PostgresSaver 实例供 LangGraph 使用
    - Run metadata 读写（P006-M4-4b 前置）
    """

    def __init__(self, config: CheckpointConfig) -> None:
        config.validate()
        self._config = config
        self._saver: PostgresSaver | None = None
        self._saver_context: Any | None = None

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
        self._saver_context = PostgresSaver.from_conn_string(self._config.dsn)
        self._saver = self._saver_context.__enter__()
        # setup() 是幂等的（CREATE TABLE IF NOT EXISTS）
        self._saver.setup()
        logger.info("checkpoint_setup_done")

    def close(self) -> None:
        """释放连接资源。"""
        if self._saver_context is not None:
            self._saver_context.__exit__(None, None, None)
            self._saver_context = None
        self._saver = None
        logger.info("checkpoint_closed")

    def save_run_metadata(
        self,
        agent_run_id: str,
        metadata: RunMetadata,
    ) -> None:
        """保存 Run metadata 到 Checkpoint metadata dict。

        使用 agent_run_id 作为 thread_id，创建一个最小 Checkpoint。
        """
        saver = self.get_saver()
        config = {"configurable": {"thread_id": agent_run_id, "checkpoint_ns": ""}}

        # 构造最小 Checkpoint（空 channel_values）
        checkpoint: dict[str, Any] = {
            "v": 1,
            "id": agent_run_id,  # 使用 agent_run_id 作为 checkpoint_id
            "ts": metadata.get("created_at", ""),
            "channel_values": {},
            "channel_versions": {},
            "versions_seen": {},
        }

        # 构造 metadata（包含 run_metadata）
        checkpoint_metadata: dict[str, Any] = {
            "source": "input",
            "step": -1,
            RUN_METADATA_KEY: metadata,
        }

        saver.put(config, checkpoint, checkpoint_metadata, {})  # type: ignore[arg-type]
        logger.info("save_run_metadata agent_run_id=%s", agent_run_id)

    def load_run_metadata(self, agent_run_id: str) -> RunMetadata | None:
        """从 Checkpoint metadata dict 加载 Run metadata。"""
        saver = self.get_saver()
        # Read metadata directly. Older minimal checkpoints did not contain the
        # LangGraph checkpoint "v" field and cannot be deserialized by get_tuple.
        with saver._cursor() as cur:
            cur.execute(
                "SELECT metadata FROM checkpoints WHERE thread_id = %s "
                "ORDER BY checkpoint_id DESC LIMIT 1",
                (agent_run_id,),
            )
            row = cur.fetchone()
        if row is None:
            return None
        metadata = row.get("metadata", {})
        run_metadata = metadata.get(RUN_METADATA_KEY)
        if run_metadata is None:
            return None

        logger.info("load_run_metadata agent_run_id=%s", agent_run_id)
        return run_metadata  # type: ignore[return-value]

    def list_run_metadata(self) -> list[RunMetadata]:
        """列出所有 Run metadata（重启恢复用）。

        遍历所有 Checkpoint，提取 run_metadata。
        注意：如果 Run 数量很大，可能需要优化（如只加载最近 24 小时）。
        """
        saver = self.get_saver()

        # 使用 SQL 查询所有包含 run_metadata 的 Checkpoint
        # PostgresSaver 没有直接提供 list 方法，需要通过 SQL 查询
        results: list[RunMetadata] = []

        # 方案：遍历所有 thread_id（通过 SQL 查询）
        # 由于 PostgresSaver 没有提供 list_threads 方法，我们需要直接查询数据库
        # 但为了保持模块边界，我们使用 saver 的内部连接
        try:
            # PostgresSaver.from_conn_string uses a single connection. Do not call
            # load_run_metadata while this cursor is still open, or startup
            # recovery deadlocks as soon as at least one checkpoint exists.
            with saver._cursor() as cur:
                cur.execute(
                    "SELECT DISTINCT thread_id FROM checkpoints WHERE thread_id IS NOT NULL"
                )
                rows = cur.fetchall()

            thread_ids = [str(row.get("thread_id", "")) for row in rows]
            for thread_id in thread_ids:
                if not thread_id:
                    continue
                run_meta = self.load_run_metadata(thread_id)
                if run_meta is not None:
                    results.append(run_meta)

        except Exception as ex:
            logger.warning("list_run_metadata_failed error=%s", ex)

        logger.info("list_run_metadata count=%d", len(results))
        return results
