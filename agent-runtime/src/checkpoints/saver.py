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
from checkpoints.operations import (
    RuntimeOperationsCounts,
    RuntimeRunStatusRow,
    read_operations_counts,
    read_run_status,
)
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
        self._config.validate()
        if not self._config.enabled:
            raise RuntimeError("Checkpoint storage is not configured")
        ctx = PostgresSaver.from_conn_string(self._config.connection_string(), pipeline=False)
        saver = ctx.__enter__()
        try:
            self._verify_storage()
        except Exception:
            ctx.__exit__(None, None, None)
            raise
        self._saver = saver
        self._conn_ctx = ctx
        logger.info("checkpoint_setup_done")

    def _verify_storage(self) -> None:
        """Bounded read-only probe: identity, schema version and effective privileges."""
        with psycopg.connect(self._config.connection_string(), autocommit=True) as connection:
            row = connection.execute(
                "SELECT current_user, current_database(), rolsuper, rolbypassrls, "
                "rolcreatedb, rolcreaterole, has_schema_privilege(current_user,'public','CREATE') "
                "FROM pg_roles WHERE rolname=current_user"
            ).fetchone()
            if row is None or row[:2] != ("agent_role", "agent_runtime") or any(row[2:]):
                raise RuntimeError("Checkpoint role is not least privileged")
            tables = ("checkpoints", "checkpoint_blobs", "checkpoint_writes")
            for table in tables:
                connection.execute(
                    sql.SQL("SELECT 1 FROM {} LIMIT 0").format(sql.Identifier(table))
                )
                for privilege in ("SELECT", "INSERT", "UPDATE", "DELETE"):
                    allowed = connection.execute(
                        "SELECT has_table_privilege(current_user,%s,%s)", (table, privilege)
                    ).fetchone()
                    if allowed is None or not allowed[0]:
                        raise RuntimeError("Checkpoint privileges are incomplete")
            version = connection.execute("SELECT max(v) FROM checkpoint_migrations").fetchone()
            if version is None or version[0] != len(PostgresSaver.MIGRATIONS) - 1:
                raise RuntimeError("Run the independent Checkpoint initializer")

    def is_ready(self) -> bool:
        saver = self._saver
        if saver is None or getattr(saver.conn, "closed", False):
            return False
        try:
            self._verify_storage()
            # libpq.closed may stay false until IO observes a terminated backend.
            # Probe the actual long-lived connection under the Saver's own lock.
            # Do not enter saver._cursor() here: it would acquire this lock twice.
            if not saver.lock.acquire(timeout=1.0):
                return False
            try:
                connection = cast("psycopg.Connection[Any]", saver.conn)
                with connection.cursor() as cursor:
                    cursor.execute("SELECT 1")
                    cursor.fetchone()
            finally:
                saver.lock.release()
            return True
        except Exception:
            return False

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

    def read_operations_counts(
        self,
        *,
        tenant_id: str,
        community_id: str,
        agent_types: list[str],
        known_states: list[str],
        failure_window_minutes: int,
        running_age_seconds: int,
    ) -> RuntimeOperationsCounts:
        """Read only aggregate fields, independently of the graph writer connection."""
        return read_operations_counts(
            self._config.connection_string(),
            tenant_id=tenant_id,
            community_id=community_id,
            agent_types=agent_types,
            known_states=known_states,
            failure_window_minutes=failure_window_minutes,
            running_age_seconds=running_age_seconds,
        )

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

    def read_run_status(
        self,
        *,
        run_id: str,
        tenant_id: str,
        community_id: str,
        agent_type: str,
    ) -> RuntimeRunStatusRow | None:
        """Read a Run status with one bounded, scoped metadata query."""
        return read_run_status(
            self._config.connection_string(),
            run_id=run_id,
            tenant_id=tenant_id,
            community_id=community_id,
            agent_type=agent_type,
        )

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
