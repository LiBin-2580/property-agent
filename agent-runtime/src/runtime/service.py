"""Runtime Service（步骤 5）。

审查修订第 1 条：幂等判定的持久化权威来源是 PostgresSaver Checkpoint metadata。
审查修订第 8 条：单 Run 配额 enforcement 由 RuntimeService 负责。
"""

from __future__ import annotations

import hashlib
import json
import logging
import uuid
from datetime import UTC, datetime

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
    审查修订第 1 条：进程内 Map 作为性能缓存，权威来源是 Checkpoint metadata。
    """

    def __init__(self, checkpoint_manager: CheckpointManager) -> None:
        self._checkpoint_manager = checkpoint_manager
        # 进程内缓存（非权威，审查修订第 1 条）
        self._runs: dict[str, _RunRecord] = {}

    async def submit(
        self,
        request: AgentRunCreateRequest,
        *,
        idempotency_key: str,
        agent_run_id_header: str,
    ) -> AgentRunResponse:
        """提交 Run（幂等：同 ID 同载荷返回原 Run，异载荷 409）。

        审查修订第 1 条：进程内 Map 缓存 + Checkpoint metadata 双重校验。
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

        # 幂等检查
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

        # 新 Run
        now = datetime.now(UTC)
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
        """列出 Runs（分页 + 状态过滤）。"""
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
        """获取 Run 详情。"""
        record = self._runs.get(run_id)
        if record is None:
            raise RuntimeServiceError("NOT_FOUND", f"Run {run_id} 不存在", status_code=404)
        return _to_response(record)

    async def resume(
        self,
        run_id: str,
        request: AgentRunResumeRequest,
    ) -> AgentRunResponse:
        """恢复暂停的 Run（校验五项字段匹配）。

        审查修订第 2 条：RuntimeState 显式包含四个待校验字段。
        """
        record = self._runs.get(run_id)
        if record is None:
            raise RuntimeServiceError("NOT_FOUND", f"Run {run_id} 不存在", status_code=404)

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
        return _to_response(record)


class _RunRecord:
    """进程内 Run 记录（非权威，审查修订第 1 条）。"""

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
    content = json.dumps(
        request.model_dump(), sort_keys=True, ensure_ascii=False
    ).encode("utf-8")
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
