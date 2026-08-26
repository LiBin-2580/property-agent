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

    def __init__(self, mock_response: dict[str, Any]) -> None:
        self._mock_response = mock_response
        self.call_count = 0

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
    ) -> ChatCompletionResponse:
        """返回用例预置的 mockModelResponse。"""
        self.call_count += 1
        return ChatCompletionResponse(
            id=f"mock-{uuid.uuid4()}",
            model="mimo-v2.5-mock",
            content=json.dumps(self._mock_response, ensure_ascii=False),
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
            if mock is not None:
                results = mock.get("results", [])
                return ToolResult(
                    requestId=request_id,
                    outcome=ToolOutcome.EXECUTED,
                    result={"results": results},
                )
            # 默认：返回一个 PUBLISHED 条目
            default_item = {
                "reference": "KB-DEFAULT",
                "title": "默认条目",
                "snippet": "默认内容",
            }
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={"results": [default_item]},
            )

        if tool_name == "query_context":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={
                    "conversationId": "mock-conv-id",
                    "status": "OPEN",
                    "controlState": "AGENT_ACTIVE",
                },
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
