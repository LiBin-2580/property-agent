"""客服两步式 LLM Wiki 测试数据构造器（P018）。"""

from __future__ import annotations

import json
from typing import Any

from model_gateway.schemas import ChatCompletionResponse
from tool_client.schemas import ToolOutcome, ToolResult

ARTICLE_ID = "6eda3720-0d45-5a2b-ba42-c80233e804a0"
PAGE_ID = "4d191b82-c656-51d2-9e21-a6f71558d534"
VERSION_ID = "a7339496-cf43-543b-ba5f-71b307710a46"
SECTION_ID = "51dd26f6-2fef-53e3-88e4-15679e1a1205"
ANCHOR = "section-1"
CONTENT = "住宅物业费标准为每平米每月2.5元，商铺为每平米每月5元。"


def model_response(payload: dict[str, Any]) -> ChatCompletionResponse:
    return ChatCompletionResponse(
        id="model-response",
        model="mock-model",
        content=json.dumps(payload, ensure_ascii=False),
    )


def context_result(control_state: str = "AGENT_ACTIVE") -> ToolResult:
    return ToolResult(
        requestId="context-request",
        outcome=ToolOutcome.EXECUTED,
        result={
            "conversation": {
                "id": "conversation-1",
                "status": "OPEN",
                "controlState": control_state,
            },
            "recentMessages": [
                {
                    "id": "message-previous",
                    "senderType": "OWNER",
                    "content": "我上次问的是物业费缴纳时间",
                    "createdAt": "2026-09-09T01:00:00Z",
                },
                {
                    "id": "message-current",
                    "senderType": "OWNER",
                    "content": "物业费逾期后怎么处理？",
                    "createdAt": "2026-09-09T01:01:00Z",
                },
            ],
        },
    )


def page_index_item(**overrides: Any) -> dict[str, Any]:
    item: dict[str, Any] = {
        "pageId": PAGE_ID,
        "title": "物业费缴纳说明",
        "pageType": "FAQ",
        "category": "收费管理",
        "summary": "逾期缴费与到期日核对说明。",
        "aliases": ["物业费", "管理费"],
        "headings": ["缴费时间", "逾期处理"],
        "supersededByPageId": None,
    }
    item.update(overrides)
    return item


def section_item(**overrides: Any) -> dict[str, Any]:
    item: dict[str, Any] = {
        "sectionId": SECTION_ID,
        "versionId": VERSION_ID,
        "articleId": ARTICLE_ID,
        "anchor": ANCHOR,
        "heading": "缴费时间",
        "headingPath": ["物业费缴纳说明", "缴费时间"],
        "content": CONTENT,
    }
    item.update(overrides)
    return item


def read_page(**overrides: Any) -> dict[str, Any]:
    page: dict[str, Any] = {
        "pageId": PAGE_ID,
        "versionId": VERSION_ID,
        "title": "物业费缴纳说明",
        "category": "收费管理",
        "sections": [section_item()],
        "linkedHints": [],
    }
    page.update(overrides)
    return page


def wiki_index_result(
    *,
    mode: str = "FLAT",
    pages: list[dict[str, Any]] | None = None,
    categories: list[dict[str, Any]] | None = None,
    total_pages: int | None = None,
    outcome: ToolOutcome = ToolOutcome.EXECUTED,
    error: dict[str, object] | None = None,
) -> ToolResult:
    resolved_pages = [page_index_item()] if pages is None else pages
    return ToolResult(
        requestId="wiki-index-request",
        outcome=outcome,
        result={
            "mode": mode,
            "totalPages": len(resolved_pages) if total_pages is None else total_pages,
            "pages": [] if mode == "CATEGORIES_REQUIRED" else resolved_pages,
            "categories": categories or [],
        },
        error=error,
    )


def wiki_read_result(
    *,
    pages: list[dict[str, Any]] | None = None,
    truncated: bool = False,
    outcome: ToolOutcome = ToolOutcome.EXECUTED,
    error: dict[str, object] | None = None,
) -> ToolResult:
    return ToolResult(
        requestId="wiki-read-request",
        outcome=outcome,
        result={
            "pages": [read_page()] if pages is None else pages,
            "truncated": truncated,
        },
        error=error,
    )


def initial_state(**overrides: Any) -> dict[str, object]:
    state: dict[str, object] = {
        "agent_run_id": "agent-run-1",
        "tenant_id": "tenant-1",
        "community_id": "community-1",
        "conversation_id": "conversation-1",
        "message_id": "message-current",
        "correlation_id": "correlation-1",
        "payload_version": "agent-run-v1",
        "raw_message": "物业费逾期后怎么处理？",
        "sender_type": "OWNER",
        "channel": "OWNER_WEB",
    }
    state.update(overrides)
    return state


def classify_answer(
    *,
    intent_type: str = "CONSULTATION",
    confidence: float = 0.95,
    evidence: str = "询问物业费逾期",
    action_plan: str = "ANSWER",
) -> dict[str, Any]:
    return {
        "intents": [{
            "type": intent_type,
            "confidence": confidence,
            "evidence": evidence,
            "relatedUnitId": None,
        }],
        "clarificationQuestions": [],
        "actionPlan": action_plan,
    }


def nav_matched(page_ids: list[str] | None = None) -> dict[str, Any]:
    return {
        "matchStatus": "MATCHED",
        "selectedPageIds": [PAGE_ID] if page_ids is None else page_ids,
        "reason": "标题与摘要覆盖当前咨询",
    }


def nav_no_match() -> dict[str, Any]:
    return {"matchStatus": "NO_MATCH", "selectedPageIds": [], "reason": "目录无相关页面"}


def answer_sufficient(
    *,
    content: str = "请在账单页查看到期日并联系物业确认。",
    used_section_ids: list[str] | None = None,
) -> dict[str, Any]:
    return {
        "evidenceSufficiency": "SUFFICIENT",
        "content": content,
        "usedSectionIds": [SECTION_ID] if used_section_ids is None else used_section_ids,
    }


def reply_result(
    *,
    outcome: ToolOutcome = ToolOutcome.EXECUTED,
    error: dict[str, object] | None = None,
) -> ToolResult:
    return ToolResult(
        requestId="reply-request",
        outcome=outcome,
        result={"messageId": "reply-message-1"} if error is None else None,
        error=error,
    )


def work_item_result() -> ToolResult:
    return ToolResult(
        requestId="work-item-request",
        outcome=ToolOutcome.WORK_ITEM_CREATED,
        result={"workItemId": "work-item-1"},
    )
