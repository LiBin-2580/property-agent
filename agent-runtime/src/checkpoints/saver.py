"""PostgresSaver 工厂与幂等 setup（步骤 4）。

审查修订第 6 条：Checkpoint 依赖 uv add 时机在步骤 1 已确认。
本模块只创建 Saver、幂等建表和连接管理；不读写 property_app。

P006-M4-4b 前置：新增 Run metadata 读写能力，支持进程重启恢复。
"""

from __future__ import annotations

import logging
from typing import Any, Protocol, cast

import psycopg
from langgraph.checkpoint.postgres import PostgresSaver
from psycopg import sql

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
        # 持有 from_conn_string 的 context manager，防止 setup() 返回后被 GC
        # 触发生成器 close() 导致底层连接被关闭（M8 链路修复发现）。
        self._conn_ctx: Any | None = None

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
        # pipeline=False：langgraph pipeline 模式在 psycopg 3.3.4 下裸 cursor
        # 查询（list_run_metadata）卡 ClientRead（M8 链路修复实测）；单进程单
        # 连接场景用非 pipeline 模式足够且稳定。
        if self._config.migration_dsn:
            self._prepare_schema()

        ctx = PostgresSaver.from_conn_string(self._config.dsn, pipeline=False)
        self._saver = ctx.__enter__()
        # 持有 ctx，避免生成器被 GC 关闭底层连接（from_conn_string 内部 with conn）
        self._conn_ctx = ctx
        # 无独立 Migration DSN 时保留既有单连接模式；配置 Migration DSN 时，
        # DDL 已由 migration_role 完成，运行连接只持有 Checkpoint DML。
        if not self._config.migration_dsn:
            self._saver.setup()
        logger.info("checkpoint_setup_done")

    def _prepare_schema(self) -> None:
        """以 migration_role 幂等建表并把必要 DML 授予 Runtime 角色。"""
        with PostgresSaver.from_conn_string(
            self._config.migration_dsn, pipeline=False
        ) as migration_saver:
            migration_saver.setup()

        role = sql.Identifier(self._config.runtime_role)
        database = sql.Identifier("agent_runtime")
        with psycopg.connect(self._config.migration_dsn, autocommit=True) as connection:
            connection.execute(
                sql.SQL("REVOKE CONNECT ON DATABASE {} FROM PUBLIC").format(database)
            )
            connection.execute(
                sql.SQL("GRANT CONNECT ON DATABASE {} TO {}").format(database, role)
            )
            connection.execute(sql.SQL("GRANT USAGE ON SCHEMA public TO {}").format(role))
            connection.execute(sql.SQL("REVOKE CREATE ON SCHEMA public FROM {}").format(role))
            connection.execute(
                sql.SQL(
                    "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO {}"
                ).format(role)
            )
            connection.execute(
                sql.SQL(
                    "ALTER DEFAULT PRIVILEGES IN SCHEMA public "
                    "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO {}"
                ).format(role)
            )

    def close(self) -> None:
        """释放连接资源。"""
        if self._conn_ctx is not None:
            try:
                self._conn_ctx.__exit__(None, None, None)
            except Exception as ex:  # 关闭时异常不阻断应用退出
                logger.warning("checkpoint_close_error error=%s", ex)
            self._conn_ctx = None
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
        return cast("RunMetadata", run_metadata)

    def list_run_metadata(self) -> list[RunMetadata]:
        """列出所有 Run metadata（重启恢复用）。

        单条 SQL 直取 checkpoints.metadata（jsonb），避免逐 thread_id 调
        load_run_metadata 嵌套获取 _cursor 锁造成自死锁（M8 链路修复发现）。
        """
        saver = self.get_saver()

        results: list[RunMetadata] = []

        try:
            # PostgresSaver.from_conn_string uses a single connection. Do not call
            # load_run_metadata while this cursor is still open, or startup
            # recovery deadlocks as soon as at least one checkpoint exists.
            with saver._cursor() as cur:
                cur.execute(
                    "SELECT thread_id, metadata FROM checkpoints"
                    " WHERE thread_id IS NOT NULL AND metadata ? %s",
                    (RUN_METADATA_KEY,),
                )
                rows = cur.fetchall()

                for row in rows:
                    metadata = row.get("metadata") or {}
                    run_metadata = metadata.get(RUN_METADATA_KEY)
                    if run_metadata is not None:
                        results.append(run_metadata)

        except Exception as ex:
            logger.warning("list_run_metadata_failed error=%s", ex)

        logger.info("list_run_metadata count=%d", len(results))
        return results
