"""Runtime Service（步骤 5）。

审查修订第 1 条：幂等判定的持久化权威来源是 PostgresSaver Checkpoint metadata。
审查修订第 8 条：单 Run 配额 enforcement 由 RuntimeService 负责。

P006-M4-4b 前置：将 Run metadata 持久化到 Checkpoint metadata，支持进程重启恢复。
"""

from __future__ import annotations

import hashlib
import json
import logging
import uuid
from datetime import UTC, datetime

from checkpoints.runtime_state import RunMetadata
from checkpoints.saver import CheckpointManager
from runtime.models import (
    AgentRunCreateRequest,
    AgentRunPage,
    AgentRunResponse,
    AgentRunResumeRequest,
    AgentRunState,
    AgentType,
)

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
    """

    def __init__(self, checkpoint_manager: CheckpointManager) -> None:
        self._checkpoint_manager = checkpoint_manager
        # 进程内缓存（性能层，审查修订第 1 条）
        self._runs: dict[str, _RunRecord] = {}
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
            id=str(uuid.uuid4()),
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

        # TODO: M4-4b 异步 invoke graph
        return _to_response(record)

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
        """恢复暂停的 Run（校验五项字段匹配）。

        审查修订第 2 条：RuntimeState 显式包含四个待校验字段。
        P006-M4-4b 前置：从 Checkpoint 读取 RuntimeState 校验四字段。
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

        # TODO: M4-4b 从 Checkpoint RuntimeState 校验四字段匹配
        # 当前只校验 Run 状态
        logger.info("resume_agent_run agentRunId=%s", run_id)

        # 恢复后状态变为 RUNNING
        record.status = AgentRunState.RUNNING
        record.updated_at = datetime.now(UTC)

        # 更新 Checkpoint metadata 中的状态
        run_metadata: RunMetadata = {
            "agent_run_id": run_id,
            "agent_type": record.agent_type,
            "tenant_id": record.tenant_id,
            "community_id": record.community_id,
            "status": "RUNNING",
            "payload_hash": record.payload_hash,
            "thread_id": record.id,
            "created_at": record.created_at.isoformat(),
            "updated_at": record.updated_at.isoformat(),
        }
        self._checkpoint_manager.save_run_metadata(run_id, run_metadata)

        return _to_response(record)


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
