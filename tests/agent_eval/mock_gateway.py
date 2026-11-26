"""eval mock 网关与 fake 工具执行器。

mock 网关按用例预置的 mockModelResponse 返回固定结构化输出，
fake ToolExecutor 记录所有工具调用并按 mockToolResults 返回预置结果。
两者配合实现确定性的图行为回归评测。
"""

from __future__ import annotations

import json
import uuid
from typing import Any

from model_gateway.schemas import ChatCompletionResponse, StructuredRequest
from tool_client.schemas import ToolOutcome, ToolResult


class MockModelGateway:
    """按用例返回固定模型响应的 mock 网关。"""

    def __init__(
        self,
        mock_response: dict[str, Any],
        mock_answer_response: dict[str, Any] | None = None,
    ) -> None:
        self._mock_response = mock_response
        self._mock_answer_response = mock_answer_response
        self.call_count = 0

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
    ) -> ChatCompletionResponse:
        """返回用例预置的 mockModelResponse。"""
        self.call_count += 1
        response = self._mock_response
        if request.schema_version == "agent-answer-schema-v1":
            if self._mock_answer_response is None:
                raise ValueError("回答阶段缺少显式 mockAnswerResponse")
            response = self._mock_answer_response
        return ChatCompletionResponse(
            id=f"mock-{uuid.uuid4()}",
            model="fixed-eval-mock",
            content=json.dumps(response, ensure_ascii=False),
            finish_reason="stop",
        )


class FakeToolExecutor:
    """记录工具调用并按 mockToolResults 返回预置结果的 fake 执行器。"""

    def __init__(self, mock_tool_results: dict[str, Any] | None = None) -> None:
        self._mock_results = mock_tool_results or {}
        self.call_log: list[dict[str, Any]] = []

    def _record(self, name: str, params: dict[str, Any]) -> None:
        self.call_log.append({"name": name, "params": params})

    def _make_result(self, tool_name: str) -> ToolResult:
        """按 mockToolResults 构造返回值。"""
        mock = self._mock_results.get(tool_name)
        request_id = f"mock-req-{uuid.uuid4()}"

        if tool_name == "knowledge_search":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={"items": mock.get("items", []) if mock is not None else []},
            )

        if tool_name == "query_context":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={
                    "conversation": {
                        "id": "mock-conv-id",
                        "status": "OPEN",
                        "controlState": "AGENT_ACTIVE",
                    },
                },
            )

        if tool_name == "handoff_collection":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={"agentRunId": f"mock-collection-{uuid.uuid4()}"},
            )

        if tool_name == "reply_message":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={"messageId": f"mock-msg-{uuid.uuid4()}"},
            )

        if tool_name == "create_work_item":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.WORK_ITEM_CREATED,
                result={"workItemId": f"mock-wi-{uuid.uuid4()}"},
            )

        return ToolResult(requestId=request_id, outcome=ToolOutcome.EXECUTED, result={})

    async def query_context(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("query_context", params)
        return self._make_result("query_context")

    async def knowledge_search(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("knowledge_search", params)
        return self._make_result("knowledge_search")

    async def handoff_collection(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("handoff_collection", params)
        return self._make_result("handoff_collection")

    async def reply_message(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("reply_message", params)
        return self._make_result("reply_message")

    async def create_work_item(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("create_work_item", params)
        return self._make_result("create_work_item")

    def get_calls_by_name(self, name: str) -> list[dict[str, Any]]:
        return [c for c in self.call_log if c["name"] == name]
