"""四个白名单工具的薄封装（步骤 3）。

输入校验失败不得发 HTTP 请求；工具失败返回结构化结果，
不把异常直接暴露给模型（Agent Spec §5.4）。
"""

from __future__ import annotations

import uuid

from tool_client.client import ToolClient
from tool_client.errors import ToolClientError, ToolErrorCode
from tool_client.registry import ToolRegistry
from tool_client.schemas import (
    AgentAutoAssignRequest,
    AgentClassifyWorkOrderRequest,
    AgentCollectionHandoffRequest,
    AgentContextQueryRequest,
    AgentCreateWorkItemRequest,
    AgentCreateWorkOrderRequest,
    AgentPauseCollectionDisputeRequest,
    AgentRecordPromiseRequest,
    AgentReplyRequest,
    AgentRequestApprovalRequest,
    AgentSendReminderRequest,
    AgentSuggestRecoveryRequest,
    ToolOutcome,
    ToolResult,
    WikiIndexRequest,
    WikiReadPagesRequest,
    WorkOrderContextQueryRequest,
)


class ToolExecutor:
    """白名单工具执行器。

    审查修订第 3 条：不自动重试，只返回结构化结果；
    Runtime/Orchestrator 作为唯一重试决策层。
    """

    def __init__(self, client: ToolClient, registry: ToolRegistry) -> None:
        self._client = client
        self._registry = registry

    async def query_context(
        self,
        request: AgentContextQueryRequest,
        *,
        agent_run_id: str = "",
    ) -> ToolResult:
        """agentQueryContext（L1 只读，无需幂等键）。"""
        spec = self._registry.get("query-context")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def wiki_index(
        self,
        request: WikiIndexRequest,
        *,
        agent_run_id: str = "",
    ) -> ToolResult:
        """agentReadWikiIndex（L1 只读，无需幂等键）。"""
        spec = self._registry.get("wiki-index")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(exclude_none=True),
                agent_run_id=agent_run_id,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def wiki_read_pages(
        self,
        request: WikiReadPagesRequest,
        *,
        agent_run_id: str = "",
    ) -> ToolResult:
        """agentReadWikiPages（L1 只读，无需幂等键）。"""
        spec = self._registry.get("wiki-read-pages")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def reply_message(
        self,
        request: AgentReplyRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """agentReplyMessage（L1 写，需幂等键）。"""
        spec = self._registry.get("reply-message")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        # 写工具强制幂等键
        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "reply-message", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def create_work_item(
        self,
        request: AgentCreateWorkItemRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """agentCreateWorkItem（L3 写，需幂等键）。"""
        spec = self._registry.get("create-work-item")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "create-work-item", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def handoff_collection(
        self,
        request: AgentCollectionHandoffRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """幂等登记独立 COLLECTION Run，保留服务端可信 Agent 类型边界。"""
        spec = self._registry.get("handoff-collection")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")
        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "handoff-collection", request.model_dump()
        )
        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    # ── M5 维修 Agent 工具 ──

    async def query_work_order_context(
        self,
        request: WorkOrderContextQueryRequest,
        *,
        agent_run_id: str = "",
    ) -> ToolResult:
        """query-work-order-context（L1 只读，无需幂等键）。"""
        spec = self._registry.get("query-work-order-context")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def create_work_order(
        self,
        request: AgentCreateWorkOrderRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """create-work-order（L1 写，需幂等键）。"""
        spec = self._registry.get("create-work-order")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "create-work-order", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def classify_work_order(
        self,
        request: AgentClassifyWorkOrderRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """classify-work-order（L1 写，需幂等键）。"""
        spec = self._registry.get("classify-work-order")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "classify-work-order", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def auto_assign_work_order(
        self,
        request: AgentAutoAssignRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """auto-assign-work-order（L1 写，需幂等键）。"""
        spec = self._registry.get("auto-assign-work-order")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "auto-assign-work-order", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def request_approval(
        self,
        request: AgentRequestApprovalRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """request-approval（L2 写，需幂等键）。"""
        spec = self._registry.get("request-approval")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "request-approval", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    # ── M7 财务追缴 Agent 工具 ──

    async def record_promise(
        self,
        request: AgentRecordPromiseRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """record-payment-promise（L1 写，需幂等键）。"""
        spec = self._registry.get("record-payment-promise")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "record-payment-promise", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def pause_collection_dispute(
        self,
        request: AgentPauseCollectionDisputeRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """pause-collection-dispute（L1 写，需幂等键）。"""
        spec = self._registry.get("pause-collection-dispute")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "pause-collection-dispute", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def suggest_collection_recovery(
        self,
        request: AgentSuggestRecoveryRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """suggest-collection-recovery（L1 写，需幂等键）。"""
        spec = self._registry.get("suggest-collection-recovery")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "suggest-collection-recovery", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)

    async def send_reminder(
        self,
        request: AgentSendReminderRequest,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> ToolResult:
        """send-reminder（L1 写，需幂等键）：发送催缴提醒。"""
        spec = self._registry.get("send-reminder")
        if not spec:
            return _error_result(ToolErrorCode.FORBIDDEN, "工具未注册")

        key = idempotency_key or _generate_idempotency_key(
            agent_run_id, "send-reminder", request.model_dump()
        )

        try:
            data = await self._client.call(
                "POST",
                spec.endpoint,
                request.model_dump(),
                agent_run_id=agent_run_id,
                idempotency_key=key,
            )
            return _success_result(data)
        except ToolClientError as exc:
            return _error_result(exc.code, exc.message)


def _success_result(data: dict[str, object]) -> ToolResult:
    """构造成功 ToolResult。"""
    return ToolResult(
        requestId=str(uuid.uuid4()),
        outcome=ToolOutcome.EXECUTED,
        result=data,
    )


def _error_result(code: ToolErrorCode, message: str) -> ToolResult:
    """构造错误 ToolResult（不抛异常，交给上层决策）。"""
    outcome_map = {
        ToolErrorCode.FORBIDDEN: ToolOutcome.REJECTED,
        ToolErrorCode.STATE_CONFLICT: ToolOutcome.REJECTED,
        ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID: ToolOutcome.REJECTED,
        ToolErrorCode.AGENT_PAUSED: ToolOutcome.NEEDS_HUMAN,
        ToolErrorCode.HUMAN_TAKEOVER: ToolOutcome.NEEDS_HUMAN,
        ToolErrorCode.UNAUTHENTICATED: ToolOutcome.FAILED,
        ToolErrorCode.SERVICE_UNAVAILABLE: ToolOutcome.FAILED,
        ToolErrorCode.INVALID_INPUT: ToolOutcome.FAILED,
        ToolErrorCode.IDEMPOTENCY_CONFLICT: ToolOutcome.REJECTED,
    }
    return ToolResult(
        requestId=str(uuid.uuid4()),
        outcome=outcome_map.get(code, ToolOutcome.FAILED),
        error={"code": code.value, "message": message},
    )


def _generate_idempotency_key(agent_run_id: str, tool_name: str, payload: dict[str, object]) -> str:
    """确定性幂等键生成（SHA-256(agentRunId|toolName|payload)，ExecPlan 假设 10）。

    格式：agent-tool:<hash>，与业务幂等键命名隔离。
    """
    import hashlib

    content = f"{agent_run_id}|{tool_name}|{sorted(payload.items())}"
    digest = hashlib.sha256(content.encode("utf-8")).hexdigest()[:32]
    return f"agent-tool:{digest}"
