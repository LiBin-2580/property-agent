"""Runtime Service（步骤 5）。

审查修订第 1 条：幂等判定的持久化权威来源是 PostgresSaver Checkpoint metadata。
审查修订第 8 条：单 Run 配额 enforcement 由 RuntimeService 负责。

P006-M4-4b 前置：将 Run metadata 持久化到 Checkpoint metadata，支持进程重启恢复。
P006-M4-4b：接线 Orchestrator 异步执行与恢复。
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
from datetime import UTC, datetime, timedelta
from typing import Any

import psycopg

from checkpoints.runtime_state import RunMetadata
from checkpoints.saver import CheckpointManager
from model_gateway.client import StructuredGateway
from model_gateway.policy import RunQuotaTracker
from model_gateway.quota import QuotaEnforcingGateway, run_quota_for
from model_gateway.schemas import RunQuota
from runtime.models import (
    AgentRunCreateRequest,
    AgentRunPage,
    AgentRunResponse,
    AgentRunResumeRequest,
    AgentRunState,
    AgentType,
    RuntimeOperationsActiveRuns,
    RuntimeOperationsDailyRuns,
    RuntimeOperationsSnapshot,
    RuntimeOperationsSnapshotRequest,
    RuntimeRunStatusRequest,
    RuntimeRunStatusSnapshot,
)
from tool_client.tools import ToolExecutor

logger = logging.getLogger("runtime.service")


class RuntimeServiceError(Exception):
    """Runtime Service 业务错误。"""

    def __init__(self, code: str, message: str, status_code: int = 400) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


class RuntimeService:
    """Run 幂等登记、状态读取、异步执行入口、Resume 匹配校验。

    依赖 CheckpointManager Protocol，不直接访问业务库。
    审查修订第 1 条：进程内缓存作为性能层，权威来源是 Checkpoint metadata。
    P006-M4-4b 前置：submit 时写入 Checkpoint metadata，重启时从 Checkpoint 重建缓存。
    P006-M4-4b：接线 Orchestrator 异步执行与恢复。
    """

    def __init__(
        self,
        checkpoint_manager: CheckpointManager,
        model_gateway: StructuredGateway | None = None,
        tool_executor: ToolExecutor | None = None,
    ) -> None:
        self._checkpoint_manager = checkpoint_manager
        self._model_gateway = model_gateway
        self._tool_executor = tool_executor
        self._run_timeout_seconds = float(RunQuota().timeout_seconds)
        # 进程内缓存（性能层，审查修订第 1 条）
        self._runs: dict[str, _RunRecord] = {}
        # 异步任务注册表（Spec §8.1：task registry）
        self._tasks: dict[str, asyncio.Task[None]] = {}
        # 从 Checkpoint 重建缓存
        self._rebuild_cache_from_checkpoint()

    def _rebuild_cache_from_checkpoint(self) -> None:
        """从 Checkpoint metadata 重建进程内缓存（重启恢复）。"""
        try:
            run_metadata_list = self._checkpoint_manager.list_run_metadata()
            for metadata in run_metadata_list:
                agent_run_id = metadata.get("agent_run_id", "")
                if not agent_run_id:
                    continue

                record = _RunRecord(
                    id=metadata.get("thread_id", agent_run_id),
                    agent_run_id=agent_run_id,
                    agent_type=metadata.get("agent_type", ""),
                    tenant_id=metadata.get("tenant_id", ""),
                    community_id=metadata.get("community_id", ""),
                    status=AgentRunState(metadata.get("status", "QUEUED")),
                    payload_hash=metadata.get("payload_hash", ""),
                    created_at=_parse_iso(metadata.get("created_at", "")),
                    updated_at=_parse_iso(metadata.get("updated_at", "")),
                )
                self._runs[agent_run_id] = record

            logger.info(
                "rebuild_cache_from_checkpoint count=%d",
                len(self._runs),
            )
        except Exception as ex:
            logger.warning("rebuild_cache_from_checkpoint_failed error=%s", ex)

    async def submit(
        self,
        request: AgentRunCreateRequest,
        *,
        idempotency_key: str,
        agent_run_id_header: str,
    ) -> AgentRunResponse:
        """提交 Run（幂等：同 ID 同载荷返回原 Run，异载荷 409）。

        审查修订第 1 条：进程内缓存 + Checkpoint metadata 双重校验。
        P006-M4-4b 前置：首次写入 Checkpoint metadata。
        """
        # 校验 header agent_run_id 与 body agentRunId 一致
        if agent_run_id_header != request.agentRunId:
            raise RuntimeServiceError(
                "IDEMPOTENCY_CONFLICT",
                "header X-Agent-Run-Id 与 body agentRunId 不一致",
                status_code=409,
            )

        run_id = request.agentRunId
        payload_hash = _compute_payload_hash(request)

        # 幂等检查（优先从缓存读取）
        if run_id in self._runs:
            existing = self._runs[run_id]
            if existing.payload_hash == payload_hash:
                logger.info("submit_idempotent_hit agentRunId=%s", run_id)
                return _to_response(existing)
            raise RuntimeServiceError(
                "IDEMPOTENCY_CONFLICT",
                "同 agent_run_id 不同载荷",
                status_code=409,
            )

        # 缓存 miss，从 Checkpoint 读取
        checkpoint_metadata = self._checkpoint_manager.load_run_metadata(run_id)
        if checkpoint_metadata is not None:
            stored_hash = checkpoint_metadata.get("payload_hash", "")
            if stored_hash == payload_hash:
                # 幂等命中，重建缓存记录
                record = _RunRecord(
                    id=checkpoint_metadata.get("thread_id", run_id),
                    agent_run_id=run_id,
                    agent_type=checkpoint_metadata.get("agent_type", ""),
                    tenant_id=checkpoint_metadata.get("tenant_id", ""),
                    community_id=checkpoint_metadata.get("community_id", ""),
                    status=AgentRunState(checkpoint_metadata.get("status", "QUEUED")),
                    payload_hash=stored_hash,
                    created_at=_parse_iso(checkpoint_metadata.get("created_at", "")),
                    updated_at=_parse_iso(checkpoint_metadata.get("updated_at", "")),
                )
                self._runs[run_id] = record
                logger.info("submit_idempotent_hit_checkpoint agentRunId=%s", run_id)
                return _to_response(record)
            raise RuntimeServiceError(
                "IDEMPOTENCY_CONFLICT",
                "同 agent_run_id 不同载荷（Checkpoint）",
                status_code=409,
            )

        # 新 Run
        now = datetime.now(UTC)
        now_iso = now.isoformat()
        record = _RunRecord(
            id=run_id,
            agent_run_id=run_id,
            agent_type=request.agentType.value,
            tenant_id=request.tenantId,
            community_id=request.communityId,
            status=AgentRunState.QUEUED,
            payload_hash=payload_hash,
            created_at=now,
            updated_at=now,
        )

        # 写入 Checkpoint metadata（权威来源）
        run_metadata: RunMetadata = {
            "agent_run_id": run_id,
            "agent_type": request.agentType.value,
            "tenant_id": request.tenantId,
            "community_id": request.communityId,
            "status": "QUEUED",
            "payload_hash": payload_hash,
            "thread_id": run_id,  # thread_id = agent_run_id
            "created_at": now_iso,
            "updated_at": now_iso,
        }
        self._checkpoint_manager.save_run_metadata(run_id, run_metadata)

        # 写入进程内缓存（性能层）
        self._runs[run_id] = record

        logger.info(
            "submit_new_run agentRunId=%s agentType=%s",
            run_id,
            request.agentType.value,
        )

        # 异步 invoke graph（Spec §8.1：submit 返回 202 后后台执行）
        if self._model_gateway and self._tool_executor:
            task = asyncio.create_task(
                self._execute_run(run_id, request),
                name=f"agent-run-{run_id}",
            )
            self._tasks[run_id] = task

            # 添加完成回调
            def _done_callback(t: asyncio.Task[None], rid: str = run_id) -> None:
                self._on_task_done(rid, t)

            task.add_done_callback(_done_callback)
        else:
            logger.warning("submit_skip_async: model_gateway or tool_executor not set")

        return _to_response(record)

    def read_operations_snapshot(
        self, request: RuntimeOperationsSnapshotRequest
    ) -> RuntimeOperationsSnapshot:
        """Report durable, scoped Runtime Run counts without inspecting graph payloads."""
        try:
            counts = self._checkpoint_manager.read_operations_counts(
                tenant_id=str(request.tenantId),
                community_id=str(request.communityId),
                agent_types=[agent_type.value for agent_type in request.agentTypes],
                known_states=[state.value for state in AgentRunState],
                failure_window_minutes=request.failureWindowMinutes,
                running_age_seconds=request.runningAgeSeconds,
            )
        except (psycopg.Error, ValueError) as exc:
            logger.warning(
                "runtime_operations_snapshot_unavailable error_type=%s", type(exc).__name__
            )
            raise RuntimeServiceError(
                "CHECKPOINT_UNAVAILABLE", "Runtime operations snapshot unavailable", status_code=503
            ) from None

        return RuntimeOperationsSnapshot(
            observedAt=counts.observed_at,
            agentTypes=request.agentTypes,
            activeRuns=RuntimeOperationsActiveRuns(
                queued=counts.queued,
                running=counts.running,
                waitingApproval=counts.waiting_approval,
                waitingHuman=counts.waiting_human,
            ),
            dailyRuns=[
                RuntimeOperationsDailyRuns(
                    date=counts.today - timedelta(days=6 - index), count=count
                )
                for index, count in enumerate(counts.daily_counts)
            ],
            recentFailures=counts.recent_failures,
            longRunning=counts.long_running,
        )

    def read_run_status(self, request: RuntimeRunStatusRequest) -> RuntimeRunStatusSnapshot:
        """Read only the four public fields of the scoped Run checkpoint."""
        try:
            record = self._checkpoint_manager.read_run_status(
                run_id=str(request.runId),
                tenant_id=str(request.tenantId),
                community_id=str(request.communityId),
                agent_type=request.agentType.value,
            )
            if record is None:
                raise RuntimeServiceError("RUNTIME_RUN_NOT_FOUND", "Runtime Run not found", 404)
            if record.status is None or record.created_at is None or record.updated_at is None:
                raise ValueError("Incomplete Runtime Run metadata")
            return RuntimeRunStatusSnapshot(
                status=AgentRunState(record.status),
                createdAt=record.created_at,
                updatedAt=record.updated_at,
                observedAt=record.observed_at,
            )
        except (psycopg.Error, ValueError) as exc:
            logger.warning("runtime_run_status_unavailable error_type=%s", type(exc).__name__)
            raise RuntimeServiceError(
                "CHECKPOINT_UNAVAILABLE", "Runtime Run status unavailable", status_code=503
            ) from None

    async def list_runs(
        self,
        offset: int = 0,
        limit: int = 20,
        status_filter: AgentRunState | None = None,
    ) -> AgentRunPage:
        """列出 Runs（分页 + 状态过滤）。

        P006-M4-4b 前置：优先从缓存读取。
        """
        items = list(self._runs.values())
        if status_filter:
            items = [r for r in items if r.status == status_filter]
        total = len(items)
        page = items[offset : offset + limit]
        return AgentRunPage(
            total=total,
            offset=offset,
            limit=limit,
            items=[_to_response(r) for r in page],
        )

    async def get_run(self, run_id: str) -> AgentRunResponse:
        """获取 Run 详情。

        P006-M4-4b 前置：优先从缓存读取，miss 时从 Checkpoint 读取。
        """
        # 优先从缓存读取
        record = self._runs.get(run_id)
        if record is not None:
            return _to_response(record)

        # 缓存 miss，从 Checkpoint 读取
        checkpoint_metadata = self._checkpoint_manager.load_run_metadata(run_id)
        if checkpoint_metadata is None:
            raise RuntimeServiceError("NOT_FOUND", f"Run {run_id} 不存在", status_code=404)

        # 重建缓存记录
        record = _RunRecord(
            id=checkpoint_metadata.get("thread_id", run_id),
            agent_run_id=run_id,
            agent_type=checkpoint_metadata.get("agent_type", ""),
            tenant_id=checkpoint_metadata.get("tenant_id", ""),
            community_id=checkpoint_metadata.get("community_id", ""),
            status=AgentRunState(checkpoint_metadata.get("status", "QUEUED")),
            payload_hash=checkpoint_metadata.get("payload_hash", ""),
            created_at=_parse_iso(checkpoint_metadata.get("created_at", "")),
            updated_at=_parse_iso(checkpoint_metadata.get("updated_at", "")),
        )
        self._runs[run_id] = record
        return _to_response(record)

    async def resume(
        self,
        run_id: str,
        request: AgentRunResumeRequest,
    ) -> AgentRunResponse:
        """校验恢复入口，缺少持久审批中断时安全拒绝。

        当前只有 Run metadata，未保存可验证的审批四字段或 Graph interrupt；
        在接入真实恢复前不能将请求声明当作审批证据或返回虚假的 RUNNING。
        """
        # 从缓存或 Checkpoint 读取 Run 记录
        record = self._runs.get(run_id)
        if record is None:
            checkpoint_metadata = self._checkpoint_manager.load_run_metadata(run_id)
            if checkpoint_metadata is None:
                raise RuntimeServiceError("NOT_FOUND", f"Run {run_id} 不存在", status_code=404)

            record = _RunRecord(
                id=checkpoint_metadata.get("thread_id", run_id),
                agent_run_id=run_id,
                agent_type=checkpoint_metadata.get("agent_type", ""),
                tenant_id=checkpoint_metadata.get("tenant_id", ""),
                community_id=checkpoint_metadata.get("community_id", ""),
                status=AgentRunState(checkpoint_metadata.get("status", "QUEUED")),
                payload_hash=checkpoint_metadata.get("payload_hash", ""),
                created_at=_parse_iso(checkpoint_metadata.get("created_at", "")),
                updated_at=_parse_iso(checkpoint_metadata.get("updated_at", "")),
            )
            self._runs[run_id] = record

        if record.status != AgentRunState.WAITING_APPROVAL:
            raise RuntimeServiceError(
                "STATE_CONFLICT",
                f"Run 状态为 {record.status.value}，非 WAITING_APPROVAL",
                status_code=409,
            )

        raise RuntimeServiceError(
            "STATE_CONFLICT",
            "缺少可验证的持久审批恢复状态，无法恢复 Run",
            status_code=409,
        )

    async def _execute_run(self, run_id: str, request: AgentRunCreateRequest) -> None:
        """异步执行 Agent Run。

        Spec §8.1：submit 返回 202 后后台执行，异常必须回写稳定状态。
        P018：每次 Run 实例化 `RunQuotaTracker` 并接入模型网关，超限在调用前 fail closed。
        """
        from orchestrator.graph import build_orchestrator_graph

        logger.info("_execute_run_start agentRunId=%s", run_id)

        record = self._runs.get(run_id)
        if record is None:
            logger.error("_execute_run_not_found agentRunId=%s", run_id)
            return

        # 更新状态为 RUNNING
        record.status = AgentRunState.RUNNING
        record.updated_at = datetime.now(UTC)
        self._update_checkpoint_status(run_id, record, "RUNNING")

        try:
            # 构建 Orchestrator 图
            if not self._model_gateway or not self._tool_executor:
                logger.error("_execute_run_missing_dependencies agentRunId=%s", run_id)
                record.status = AgentRunState.FAILED
                return

            quota_tracker = RunQuotaTracker(quota=run_quota_for(request.agentType.value))
            quota_tracker.start()
            gateway = QuotaEnforcingGateway(self._model_gateway, quota_tracker)
            graph = build_orchestrator_graph(gateway, self._tool_executor)
            compiled_graph = graph.compile()

            # 构造初始状态
            from orchestrator.state import OrchestratorState

            payload = request.payload or {}
            initial_state: OrchestratorState = {
                "agent_run_id": run_id,
                "tenant_id": request.tenantId,
                "community_id": request.communityId,
                "conversation_id": str(payload.get("conversationId", "")),
                "message_id": str(payload.get("messageId", "")),
                "correlation_id": request.correlationId or "",
                "payload_version": request.payloadVersion,
                "raw_message": str(payload.get("content", "")),
                "sender_type": str(payload.get("senderType", "")),
                "channel": str(payload.get("channel", "")),
                "work_order_id": str(payload.get("workOrderId", "")),
                "agent_type": request.agentType.value,
            }

            # 执行图
            async with asyncio.timeout(self._run_timeout_seconds):
                result: dict[str, Any] = await compiled_graph.ainvoke(initial_state)

            # 根据结果更新状态
            last_error = result.get("last_error_code", "")
            if last_error:
                record.status = AgentRunState.FAILED
                logger.warning("_execute_run_failed agentRunId=%s error=%s", run_id, last_error)
            else:
                record.status = AgentRunState.SUCCEEDED
                logger.info("_execute_run_succeeded agentRunId=%s", run_id)

        except TimeoutError:
            logger.warning("_execute_run_timeout agentRunId=%s", run_id)
            record.status = AgentRunState.FAILED
        except Exception as ex:
            logger.error("_execute_run_exception agentRunId=%s error=%s", run_id, ex)
            record.status = AgentRunState.FAILED

        finally:
            record.updated_at = datetime.now(UTC)
            self._update_checkpoint_status(run_id, record, record.status.value)
            # 从任务注册表移除
            self._tasks.pop(run_id, None)

    def _on_task_done(self, run_id: str, task: asyncio.Task[None]) -> None:
        """任务完成回调。

        Spec §8.1：使用 done callback 回写异常。
        """
        if task.cancelled():
            logger.warning("_on_task_done_cancelled agentRunId=%s", run_id)
            record = self._runs.get(run_id)
            if record:
                record.status = AgentRunState.CANCELLED
                record.updated_at = datetime.now(UTC)
                self._update_checkpoint_status(run_id, record, "CANCELLED")
        elif task.exception():
            logger.error("_on_task_done_exception agentRunId=%s error=%s", run_id, task.exception())
            record = self._runs.get(run_id)
            if record:
                record.status = AgentRunState.FAILED
                record.updated_at = datetime.now(UTC)
                self._update_checkpoint_status(run_id, record, "FAILED")

    def _update_checkpoint_status(self, run_id: str, record: _RunRecord, status: str) -> None:
        """更新 Checkpoint metadata 中的状态。"""
        run_metadata: RunMetadata = {
            "agent_run_id": run_id,
            "agent_type": record.agent_type,
            "tenant_id": record.tenant_id,
            "community_id": record.community_id,
            "status": status,
            "payload_hash": record.payload_hash,
            "thread_id": record.id,
            "created_at": record.created_at.isoformat(),
            "updated_at": record.updated_at.isoformat(),
        }
        self._checkpoint_manager.save_run_metadata(run_id, run_metadata)


class _RunRecord:
    """进程内 Run 记录（性能层，审查修订第 1 条）。"""

    __slots__ = (
        "id",
        "agent_run_id",
        "agent_type",
        "tenant_id",
        "community_id",
        "status",
        "payload_hash",
        "created_at",
        "updated_at",
    )

    def __init__(
        self,
        *,
        id: str,
        agent_run_id: str,
        agent_type: str,
        tenant_id: str,
        community_id: str,
        status: AgentRunState,
        payload_hash: str,
        created_at: datetime,
        updated_at: datetime,
    ) -> None:
        self.id = id
        self.agent_run_id = agent_run_id
        self.agent_type = agent_type
        self.tenant_id = tenant_id
        self.community_id = community_id
        self.status = status
        self.payload_hash = payload_hash
        self.created_at = created_at
        self.updated_at = updated_at


def _compute_payload_hash(request: AgentRunCreateRequest) -> str:
    """计算规范化载荷 hash（SHA-256）。"""
    content = json.dumps(request.model_dump(), sort_keys=True, ensure_ascii=False).encode("utf-8")
    return hashlib.sha256(content).hexdigest()


def _to_response(record: _RunRecord) -> AgentRunResponse:
    """将内部记录转为 API 响应。"""
    return AgentRunResponse(
        id=record.id,
        agentRunId=record.agent_run_id,
        agentType=AgentType(record.agent_type),
        status=record.status,
        createdAt=record.created_at,
        updatedAt=record.updated_at,
    )


def _parse_iso(iso_str: str) -> datetime:
    """解析 ISO 8601 字符串为 datetime。"""
    if not iso_str:
        return datetime.now(UTC)
    try:
        return datetime.fromisoformat(iso_str)
    except ValueError:
        return datetime.now(UTC)
