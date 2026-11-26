"""eval mock 网关与 fake 工具执行器。

mock 网关按用例预置的 mockModelResponse / mockWikiNavigateResponse /
mockWikiCategoryResponse / mockAnswerResponse 返回固定结构化输出，
fake ToolExecutor 记录所有工具调用并按 mockToolResults 返回预置结果。
两者配合实现确定性的图行为回归评测（P018 两步式 LLM Wiki 导航）。
"""

from __future__ import annotations

import json
import uuid
from typing import Any

from model_gateway.schemas import ChatCompletionResponse, StructuredRequest
from tool_client.schemas import ToolOutcome, ToolResult

_CLASSIFY_SCHEMA = "agent-output-schema-v1"
_WIKI_CATEGORY_SCHEMA = "agent-wiki-category-schema-v1"
_WIKI_NAVIGATE_SCHEMA = "agent-wiki-navigate-schema-v1"
_ANSWER_SCHEMA = "agent-answer-schema-v2"


class MockModelGateway:
    """按用例分阶段返回固定模型响应的 mock 网关。"""

    def __init__(
        self,
        mock_response: dict[str, Any],
        mock_answer_response: dict[str, Any] | None = None,
        mock_wiki_navigate_response: dict[str, Any] | None = None,
        mock_wiki_category_response: dict[str, Any] | None = None,
    ) -> None:
        self._mock_response = mock_response
        self._mock_answer_response = mock_answer_response
        self._mock_wiki_navigate_response = mock_wiki_navigate_response
        self._mock_wiki_category_response = mock_wiki_category_response
        self.call_count = 0

    def _response_for(self, schema_version: str) -> dict[str, Any]:
        if schema_version == _ANSWER_SCHEMA:
            if self._mock_answer_response is None:
                raise ValueError("回答阶段缺少显式 mockAnswerResponse")
            return self._mock_answer_response
        if schema_version == _WIKI_NAVIGATE_SCHEMA:
            if self._mock_wiki_navigate_response is None:
                raise ValueError("目录导航阶段缺少显式 mockWikiNavigateResponse")
            return self._mock_wiki_navigate_response
        if schema_version == _WIKI_CATEGORY_SCHEMA:
            if self._mock_wiki_category_response is None:
                raise ValueError("分类选择阶段缺少显式 mockWikiCategoryResponse")
            return self._mock_wiki_category_response
        if schema_version != _CLASSIFY_SCHEMA:
            raise ValueError(f"未预期的 eval schema: {schema_version}")
        return self._mock_response

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        """返回用例预置的分阶段 mock 响应。"""
        self.call_count += 1
        response = self._response_for(request.schema_version)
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

    def _write_result(self, tool_name: str) -> ToolResult:
        """写工具支持预置 REJECTED/NEEDS_HUMAN，用于 TOCTOU 转人工回归。"""
        mock = self._mock_results.get(tool_name) or {}
        request_id = f"mock-req-{uuid.uuid4()}"
        outcome = mock.get("outcome")
        if outcome is not None:
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome(outcome),
                result=mock.get("result"),
                error=mock.get("error"),
            )
        if tool_name == "reply_message":
            return ToolResult(
                requestId=request_id,
                outcome=ToolOutcome.EXECUTED,
                result={"messageId": f"mock-msg-{uuid.uuid4()}"},
            )
        return ToolResult(
            requestId=request_id,
            outcome=ToolOutcome.WORK_ITEM_CREATED,
            result={"workItemId": f"mock-wi-{uuid.uuid4()}"},
        )

    async def query_context(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("query_context", params)
        return ToolResult(
            requestId=f"mock-req-{uuid.uuid4()}",
            outcome=ToolOutcome.EXECUTED,
            result={
                "conversation": {
                    "id": "mock-conv-id",
                    "status": "OPEN",
                    "controlState": "AGENT_ACTIVE",
                },
            },
        )

    async def wiki_index(self, request: Any, **kwargs: Any) -> ToolResult:
        params = (
            request if isinstance(request, dict) else request.model_dump(exclude_none=True)
        )
        self._record("wiki_index", params)
        mock = self._mock_results.get("wiki_index") or {}
        pages = list(mock.get("pages", []))
        if params.get("mode") == "CATEGORY_PAGES":
            category = params.get("category", "")
            pages = [page for page in pages if (page.get("category") or "") == category]
            return ToolResult(
                requestId=f"mock-req-{uuid.uuid4()}",
                outcome=ToolOutcome.EXECUTED,
                result={
                    "mode": "CATEGORY_PAGES",
                    "totalPages": len(pages),
                    "pages": pages,
                    "categories": [],
                },
            )
        return ToolResult(
            requestId=f"mock-req-{uuid.uuid4()}",
            outcome=ToolOutcome.EXECUTED,
            result={
                "mode": mock.get("mode", "FLAT"),
                "totalPages": mock.get("totalPages", len(pages)),
                "pages": [] if mock.get("mode") == "CATEGORIES_REQUIRED" else pages,
                "categories": list(mock.get("categories", [])),
            },
        )

    async def wiki_read_pages(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("wiki_read_pages", params)
        mock = self._mock_results.get("wiki_read_pages") or {}
        return ToolResult(
            requestId=f"mock-req-{uuid.uuid4()}",
            outcome=ToolOutcome.EXECUTED,
            result={
                "pages": list(mock.get("pages", [])),
                "truncated": bool(mock.get("truncated", False)),
            },
        )

    async def handoff_collection(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("handoff_collection", params)
        return ToolResult(
            requestId=f"mock-req-{uuid.uuid4()}",
            outcome=ToolOutcome.EXECUTED,
            result={"agentRunId": f"mock-collection-{uuid.uuid4()}"},
        )

    async def reply_message(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("reply_message", params)
        return self._write_result("reply_message")

    async def create_work_item(self, request: Any, **kwargs: Any) -> ToolResult:
        params = request if isinstance(request, dict) else request.model_dump()
        self._record("create_work_item", params)
        return self._write_result("create_work_item")

    def get_calls_by_name(self, name: str) -> list[dict[str, Any]]:
        return [c for c in self.call_log if c["name"] == name]
