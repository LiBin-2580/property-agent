"""维修/追缴共享的轻量单步 Wiki 检索与 3.0 秒软超时静默降级模块（P018 Phase 3 Q6/Q9/Q10）。

设计不变量：
1. 目录空 0 LLM 调用返 ``EMPTY``；外发关闭返 ``OUTBOUND_DISABLED``；超预算返 ``BUDGET_EXCEEDED``。
2. 进 LLM 前执行剩余配额预检，至少为主决策保留 ``≥2`` 次调用与 ``≥6,000`` input tokens。
3. 整步由 3.0s 硬墙钟包裹（单步选页 ``attempt_timeout=2.5s / max_retries=0``、
   最多 2 页、Java ≤4,000 字）；
   任何超时、异常、非法输出或配额不足均静默返回空上下文并记 ``wiki_outcome``，绝不阻断主流程。
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from typing import Any, Literal

from model_gateway.client import StructuredGateway
from model_gateway.quota import QuotaEnforcingGateway, estimate_input_tokens
from model_gateway.schemas import ModelMessage, StructuredRequest
from tool_client.schemas import (
    ToolOutcome,
    WikiIndexRequest,
    WikiIndexResponse,
    WikiReadPagesRequest,
    WikiReadPagesResponse,
)
from tool_client.tools import ToolExecutor

logger = logging.getLogger("agents.internal_wiki")

INTERNAL_WIKI_NAV_PROMPT_VERSION = "internal-wiki-nav-v1"
INTERNAL_WIKI_NAV_SCHEMA_VERSION = "internal-wiki-nav-schema-v1"
INTERNAL_WIKI_WALL_CLOCK_SECONDS = 3.0
INTERNAL_WIKI_ATTEMPT_TIMEOUT_SECONDS = 2.5
INTERNAL_WIKI_MAX_PAGES = 2
MIN_REMAINING_CALLS_BEFORE_WIKI = 3  # 1 次 Wiki 选页 + 至少 2 次留给主决策与无副作用重试
MIN_REMAINING_INPUT_TOKENS_FOR_MAIN = 6000
_MIN_REMAINING_SECONDS_FOR_LLM = 0.2
_MAX_QUERY_CHARS = 800

WikiOutcome = Literal[
    "HIT",
    "EMPTY",
    "OUTBOUND_DISABLED",
    "BUDGET_EXCEEDED",
    "NO_MATCH",
    "TIMEOUT",
    "SKIPPED_QUOTA",
    "SKIPPED_ERROR",
]

_PROMPT_PATH = Path(__file__).parent / "prompts" / "internal-wiki-nav-v1.txt"


@lru_cache(maxsize=4)
def internal_wiki_prompt() -> str:
    """读取并缓存内部 Wiki 单步导航系统提示词，避免异步热路径阻塞磁盘 I/O。"""
    return _PROMPT_PATH.read_text(encoding="utf-8")


def _compact_pages(read_body: WikiReadPagesResponse) -> list[dict[str, Any]]:
    return [
        {
            "pageId": page.pageId,
            "title": page.title,
            "category": page.category,
            "sections": [
                {
                    "anchor": sec.anchor,
                    "heading": sec.heading,
                    "content": sec.content,
                }
                for sec in page.sections
            ],
            "linkedHints": [
                {
                    "relation": hint.relation,
                    "targetTitle": hint.targetTitle,
                    "summary": hint.summary,
                }
                for hint in page.linkedHints
            ],
        }
        for page in read_body.pages
    ]


def valid_internal_page_ids(raw: object, allowed: set[str]) -> list[str]:
    """严格校验目录内去重 pageId，上限 2 页（防幻觉 ID 注入）。"""
    if not isinstance(raw, list):
        return []
    result: list[str] = []
    seen: set[str] = set()
    for item in raw:
        if isinstance(item, str) and item in allowed and item not in seen:
            seen.add(item)
            result.append(item)
            if len(result) >= INTERNAL_WIKI_MAX_PAGES:
                break
    return result


@dataclass(frozen=True)
class InternalWikiLookupResult:
    """内部 Agent 轻量 Wiki 检索结果与观测摘要。"""

    outcome: WikiOutcome
    pages: list[dict[str, Any]]
    page_ids: list[str]
    latency_ms: int
    model_called: bool = False


async def lookup_internal_wiki(
    *,
    audience: Literal["REPAIR", "COLLECTION"],
    query_text: str,
    agent_run_id: str,
    model_gateway: StructuredGateway,
    tool_executor: ToolExecutor,
    wall_clock_seconds: float = INTERNAL_WIKI_WALL_CLOCK_SECONDS,
) -> InternalWikiLookupResult:
    """执行受 3.0 秒硬墙钟约束的单步内部 Wiki 检索，失败一律静默降级。"""
    started = time.monotonic()

    def _elapsed_ms() -> int:
        return max(0, int((time.monotonic() - started) * 1000))

    if isinstance(model_gateway, QuotaEnforcingGateway) and not model_gateway.has_remaining_budget(
        min_calls=MIN_REMAINING_CALLS_BEFORE_WIKI,
        min_input_tokens=MIN_REMAINING_INPUT_TOKENS_FOR_MAIN,
    ):
        logger.info("internal_wiki_skipped_quota audience=%s run_id=%s", audience, agent_run_id)
        return InternalWikiLookupResult("SKIPPED_QUOTA", [], [], _elapsed_ms(), False)

    model_called = False

    async def _run() -> InternalWikiLookupResult:
        nonlocal model_called
        index_res = await tool_executor.wiki_index(
            WikiIndexRequest(mode="FLAT"), agent_run_id=agent_run_id
        )
        if index_res.outcome != ToolOutcome.EXECUTED or not isinstance(index_res.result, dict):
            return InternalWikiLookupResult("SKIPPED_ERROR", [], [], _elapsed_ms(), False)

        index = WikiIndexResponse.model_validate(index_res.result)
        if index.mode == "SKIPPED" or index.skippedReason == "INTERNAL_WIKI_OUTBOUND_DISABLED":
            return InternalWikiLookupResult("OUTBOUND_DISABLED", [], [], _elapsed_ms(), False)
        if index.mode == "BUDGET_EXCEEDED":
            return InternalWikiLookupResult("BUDGET_EXCEEDED", [], [], _elapsed_ms(), False)
        if not index.pages:
            return InternalWikiLookupResult("EMPTY", [], [], _elapsed_ms(), False)

        nav_payload = json.dumps(
            {
                "audience": audience,
                "queryText": query_text[:_MAX_QUERY_CHARS],
                "catalog": [page.model_dump(exclude_none=True) for page in index.pages],
            },
            ensure_ascii=False,
        )
        nav_request = StructuredRequest(
            messages=[
                ModelMessage(role="system", content=internal_wiki_prompt()),
                ModelMessage(role="user", content=nav_payload),
            ],
            prompt_version=INTERNAL_WIKI_NAV_PROMPT_VERSION,
            schema_version=INTERNAL_WIKI_NAV_SCHEMA_VERSION,
        )

        # 二次核验：确保本次选页调用本身消耗后，仍至少给主决策留出 6,000 input tokens 安全垫。
        if isinstance(model_gateway, QuotaEnforcingGateway):
            est = estimate_input_tokens(nav_request)
            if not model_gateway.has_remaining_budget(
                min_calls=MIN_REMAINING_CALLS_BEFORE_WIKI,
                min_input_tokens=MIN_REMAINING_INPUT_TOKENS_FOR_MAIN + est,
            ):
                return InternalWikiLookupResult("SKIPPED_QUOTA", [], [], _elapsed_ms(), False)

        remaining = wall_clock_seconds - (time.monotonic() - started)
        if remaining <= _MIN_REMAINING_SECONDS_FOR_LLM:
            return InternalWikiLookupResult("TIMEOUT", [], [], _elapsed_ms(), False)

        attempt_timeout = min(INTERNAL_WIKI_ATTEMPT_TIMEOUT_SECONDS, remaining)
        model_called = True
        completion = await model_gateway.chat_structured(
            nav_request,
            agent_run_id=agent_run_id,
            max_retries=0,
            attempt_timeout=attempt_timeout,
        )
        parsed = json.loads(completion.content)
        if not isinstance(parsed, dict):
            return InternalWikiLookupResult("SKIPPED_ERROR", [], [], _elapsed_ms(), True)

        allowed_ids = {page.pageId for page in index.pages}
        selected_ids = valid_internal_page_ids(parsed.get("selectedPageIds"), allowed_ids)
        if parsed.get("matchStatus") != "MATCHED" or not selected_ids:
            return InternalWikiLookupResult("NO_MATCH", [], [], _elapsed_ms(), True)

        read_res = await tool_executor.wiki_read_pages(
            WikiReadPagesRequest(pageIds=selected_ids), agent_run_id=agent_run_id
        )
        if read_res.outcome != ToolOutcome.EXECUTED or not isinstance(read_res.result, dict):
            return InternalWikiLookupResult("SKIPPED_ERROR", [], [], _elapsed_ms(), True)

        read_body = WikiReadPagesResponse.model_validate(read_res.result)
        if read_body.skippedReason == "INTERNAL_WIKI_OUTBOUND_DISABLED":
            return InternalWikiLookupResult("OUTBOUND_DISABLED", [], [], _elapsed_ms(), True)
        if not read_body.pages:
            return InternalWikiLookupResult("NO_MATCH", [], [], _elapsed_ms(), True)

        compact_pages = _compact_pages(read_body)
        hit_ids = [page.pageId for page in read_body.pages]
        return InternalWikiLookupResult("HIT", compact_pages, hit_ids, _elapsed_ms(), True)

    try:
        result = await asyncio.wait_for(_run(), timeout=wall_clock_seconds)
    except TimeoutError:
        result = InternalWikiLookupResult("TIMEOUT", [], [], _elapsed_ms(), model_called)
        logger.warning(
            "internal_wiki_soft_timeout audience=%s run_id=%s latency_ms=%d",
            audience,
            agent_run_id,
            result.latency_ms,
        )
    except Exception as exc:
        result = InternalWikiLookupResult("SKIPPED_ERROR", [], [], _elapsed_ms(), model_called)
        logger.warning(
            "internal_wiki_degraded audience=%s run_id=%s error=%s",
            audience,
            agent_run_id,
            exc,
        )

    logger.info(
        "internal_wiki_lookup audience=%s run_id=%s wikiOutcome=%s wikiPageIds=%s wikiLatencyMs=%d",
        audience,
        agent_run_id,
        result.outcome,
        result.page_ids,
        result.latency_ms,
    )
    return result
