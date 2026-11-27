"""P018 Phase 2 检索调试沙盒无状态内部端点（仅 java-api，物理零写工具）。

复用生产客服两步式 Wiki 导航的同一套 Prompt（cs-wiki-category-v1 / cs-wiki-nav-v1 /
cs-answer-v2）与确定性防幻觉校验（目录外 pageId 拦截、usedSectionIds 校验、系统原样截
snippet）；通过 ``ModelGatewayClient.chat_curation`` 走独立限流/熔断故障域，
绝不干扰在线客服，且不改动 P017 ``_PROFILE_SOURCES`` 部署指纹。
"""

from __future__ import annotations

import json
from typing import Literal

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field, model_validator

from agents.customerservice.wiki import (
    ANSWER_PROMPT_VERSION,
    ANSWER_SCHEMA_VERSION,
    MAX_ANSWER_CHARS,
    WIKI_CATEGORY_PROMPT_VERSION,
    WIKI_CATEGORY_SCHEMA_VERSION,
    WIKI_NAV_ATTEMPT_TIMEOUT_SECONDS,
    WIKI_NAV_PROMPT_VERSION,
    WIKI_NAV_SCHEMA_VERSION,
    build_sources,
    prompt_template,
    section_index,
    user_payload,
    valid_category_names,
    valid_page_ids,
    valid_used_section_ids,
)
from agents.internal_wiki import (
    INTERNAL_WIKI_ATTEMPT_TIMEOUT_SECONDS,
    INTERNAL_WIKI_NAV_PROMPT_VERSION,
    INTERNAL_WIKI_NAV_SCHEMA_VERSION,
    internal_wiki_prompt,
    valid_internal_page_ids,
)
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import ModelMessage, StructuredRequest
from runtime.staff_model_error import model_failure_response
from service_auth.verifier import VerifiedServiceRequest
from tool_client.schemas import (
    AgentReplySource,
    WikiIndexCategoryItem,
    WikiIndexPageItem,
    WikiReadPageItem,
)

router = APIRouter(prefix="/internal/runtime/knowledge", tags=["runtime"])

_MAX_CATALOG_PAGES = 150
_MAX_CATEGORIES = 150
_SANDBOX_COMPOSE_TIMEOUT_SECONDS = 15.0


class SandboxNavigateRequest(BaseModel):
    """契约 KnowledgeSandboxNavigateRequest；额外字段直接拒绝。"""

    model_config = ConfigDict(extra="forbid")

    stage: Literal["SELECT_CATEGORIES", "SELECT_PAGES", "SELECT_INTERNAL_PAGES"]
    question: str = Field(min_length=1, max_length=500)
    audience: Literal["OWNER", "REPAIR", "COLLECTION"] | None = None
    categories: list[WikiIndexCategoryItem] = Field(
        default_factory=list, max_length=_MAX_CATEGORIES
    )
    catalog: list[WikiIndexPageItem] = Field(
        default_factory=list, max_length=_MAX_CATALOG_PAGES
    )

    @model_validator(mode="after")
    def stage_payload_present(self) -> SandboxNavigateRequest:
        if self.stage == "SELECT_CATEGORIES" and not self.categories:
            raise ValueError("SELECT_CATEGORIES 必须提供非空 categories")
        if self.stage in ("SELECT_PAGES", "SELECT_INTERNAL_PAGES") and not self.catalog:
            raise ValueError(f"{self.stage} 必须提供非空 catalog")
        if self.stage == "SELECT_INTERNAL_PAGES" and self.audience not in ("REPAIR", "COLLECTION"):
            raise ValueError("SELECT_INTERNAL_PAGES 必须指定 audience 为 REPAIR 或 COLLECTION")
        return self


class SandboxNavigateResponse(BaseModel):
    stage: Literal["SELECT_CATEGORIES", "SELECT_PAGES", "SELECT_INTERNAL_PAGES"]
    matchStatus: Literal["MATCHED", "NO_MATCH"]
    selectedCategories: list[str] = Field(default_factory=list)
    selectedPageIds: list[str] = Field(default_factory=list)
    reason: str = ""
    modelId: str
    promptVersion: str


class SandboxComposeRequest(BaseModel):
    """契约 KnowledgeSandboxComposeRequest；额外字段直接拒绝。"""

    model_config = ConfigDict(extra="forbid")

    question: str = Field(min_length=1, max_length=500)
    pages: list[WikiReadPageItem] = Field(min_length=1, max_length=3)


class SandboxComposeResponse(BaseModel):
    evidenceSufficiency: Literal["SUFFICIENT", "INSUFFICIENT"]
    content: str = ""
    sources: list[AgentReplySource] = Field(default_factory=list)
    modelId: str
    promptVersion: str
    failureReason: str | None = None


def _gateway_client(request: Request) -> ModelGatewayClient | None:
    client = getattr(request.app.state, "model_gateway_client", None)
    return client if isinstance(client, ModelGatewayClient) else None


def _require_java_caller(request: Request) -> JSONResponse | None:
    verified: VerifiedServiceRequest | None = getattr(
        request.state, "verified_service_request", None
    )
    if verified is None or verified.service_id != "java-api":
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    return None


@router.post(
    "/sandbox-navigate",
    operation_id="sandboxNavigateKnowledgeWiki",
    response_model=SandboxNavigateResponse,
    response_model_exclude_none=True,
)
async def sandbox_navigate(
    request: Request, body: SandboxNavigateRequest
) -> SandboxNavigateResponse | JSONResponse:
    """无状态复现 Step 1（两级分类或单级目录导航），物理零写工具。"""
    denied = _require_java_caller(request)
    if denied is not None:
        return denied
    client = _gateway_client(request)
    if client is None:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)

    if body.stage == "SELECT_CATEGORIES":
        system_prompt = prompt_template("cs-wiki-category-v1.txt")
        prompt_version = WIKI_CATEGORY_PROMPT_VERSION
        schema_version = WIKI_CATEGORY_SCHEMA_VERSION
        timeout_seconds = WIKI_NAV_ATTEMPT_TIMEOUT_SECONDS
        payload: dict[str, object] = {
            "currentMessage": body.question,
            "recentMessages": [],
            "categories": [category.model_dump() for category in body.categories],
        }
    elif body.stage == "SELECT_INTERNAL_PAGES":
        system_prompt = internal_wiki_prompt()
        prompt_version = INTERNAL_WIKI_NAV_PROMPT_VERSION
        schema_version = INTERNAL_WIKI_NAV_SCHEMA_VERSION
        timeout_seconds = INTERNAL_WIKI_ATTEMPT_TIMEOUT_SECONDS
        payload = {
            "audience": body.audience or "REPAIR",
            "queryText": body.question,
            "catalog": [page.model_dump(exclude_none=True) for page in body.catalog],
        }
    else:
        system_prompt = prompt_template("cs-wiki-nav-v1.txt")
        prompt_version = WIKI_NAV_PROMPT_VERSION
        schema_version = WIKI_NAV_SCHEMA_VERSION
        timeout_seconds = WIKI_NAV_ATTEMPT_TIMEOUT_SECONDS
        payload = {
            "currentMessage": body.question,
            "recentMessages": [],
            "catalog": [page.model_dump() for page in body.catalog],
        }

    structured = StructuredRequest(
        messages=[
            ModelMessage(role="system", content=system_prompt),
            ModelMessage(role="user", content=user_payload(payload)),
        ],
        prompt_version=prompt_version,
        schema_version=schema_version,
    )
    try:
        completion = await client.chat_curation(structured, http_timeout=timeout_seconds)
    except ModelGatewayError as exc:
        return model_failure_response(exc)

    parsed = _parse_json_object(completion.content)
    if parsed is None:
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)

    raw_reason = parsed.get("reason")
    reason = raw_reason.strip()[:300] if isinstance(raw_reason, str) else ""

    if body.stage == "SELECT_CATEGORIES":
        selected_categories = valid_category_names(
            parsed.get("selectedCategories"), body.categories
        )
        if not selected_categories:
            return SandboxNavigateResponse(
                stage=body.stage,
                matchStatus="NO_MATCH",
                reason=reason or "模型未选择有效 Wiki 分类",
                modelId=client.deployed_model,
                promptVersion=prompt_version,
            )
        return SandboxNavigateResponse(
            stage=body.stage,
            matchStatus="MATCHED",
            selectedCategories=selected_categories,
            reason=reason,
            modelId=client.deployed_model,
            promptVersion=prompt_version,
        )

    allowed = {page.pageId for page in body.catalog}
    raw_selected = parsed.get("selectedPageIds")
    page_ids = (
        valid_internal_page_ids(raw_selected, allowed)
        if body.stage == "SELECT_INTERNAL_PAGES"
        else valid_page_ids(raw_selected, allowed)
    )
    if parsed.get("matchStatus") != "MATCHED" or not page_ids:
        if parsed.get("matchStatus") == "MATCHED" and raw_selected:
            reason = reason or "模型返回了目录外或超限 pageId，已被防幻觉校验拦截"
        return SandboxNavigateResponse(
            stage=body.stage,
            matchStatus="NO_MATCH",
            reason=reason or "Wiki 目录无可验证匹配页面",
            modelId=client.deployed_model,
            promptVersion=prompt_version,
        )
    return SandboxNavigateResponse(
        stage=body.stage,
        matchStatus="MATCHED",
        selectedPageIds=page_ids,
        reason=reason,
        modelId=client.deployed_model,
        promptVersion=prompt_version,
    )


@router.post(
    "/sandbox-compose",
    operation_id="sandboxComposeKnowledgeAnswer",
    response_model=SandboxComposeResponse,
    response_model_exclude_none=True,
)
async def sandbox_compose(
    request: Request, body: SandboxComposeRequest
) -> SandboxComposeResponse | JSONResponse:
    """无状态复现 Step 2（基于真实章节作答 + 系统原样截 snippet），物理零写工具。"""
    denied = _require_java_caller(request)
    if denied is not None:
        return denied
    client = _gateway_client(request)
    if client is None:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)

    sections = section_index(body.pages)
    if not sections:
        return JSONResponse({"code": "INVALID_REQUEST"}, status_code=422)

    structured = StructuredRequest(
        messages=[
            ModelMessage(role="system", content=prompt_template("cs-answer-v2.txt")),
            ModelMessage(
                role="user",
                content=user_payload(
                    {
                        "currentMessage": body.question,
                        "recentMessages": [],
                        "pages": [page.model_dump() for page in body.pages],
                        "allowedSectionIds": list(sections),
                    }
                ),
            ),
        ],
        prompt_version=ANSWER_PROMPT_VERSION,
        schema_version=ANSWER_SCHEMA_VERSION,
    )
    try:
        completion = await client.chat_curation(
            structured, http_timeout=_SANDBOX_COMPOSE_TIMEOUT_SECONDS
        )
    except ModelGatewayError as exc:
        return model_failure_response(exc)

    parsed = _parse_json_object(completion.content)
    if parsed is None:
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)

    sufficiency = parsed.get("evidenceSufficiency")
    if sufficiency == "INSUFFICIENT":
        return SandboxComposeResponse(
            evidenceSufficiency="INSUFFICIENT",
            modelId=client.deployed_model,
            promptVersion=ANSWER_PROMPT_VERSION,
            failureReason="知识依据不足（模型判定 INSUFFICIENT）",
        )
    if sufficiency != "SUFFICIENT":
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)

    used_section_ids = valid_used_section_ids(parsed.get("usedSectionIds"), sections)
    if used_section_ids is None:
        return SandboxComposeResponse(
            evidenceSufficiency="INSUFFICIENT",
            modelId=client.deployed_model,
            promptVersion=ANSWER_PROMPT_VERSION,
            failureReason="回答未提供有效章节引用或包含非法 sectionId，已被防幻觉校验拦截",
        )
    content = parsed.get("content")
    if not isinstance(content, str) or not content.strip():
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)

    return SandboxComposeResponse(
        evidenceSufficiency="SUFFICIENT",
        content=content.strip()[:MAX_ANSWER_CHARS],
        sources=build_sources(used_section_ids, sections),
        modelId=client.deployed_model,
        promptVersion=ANSWER_PROMPT_VERSION,
    )


def _parse_json_object(raw: str) -> dict[str, object] | None:
    try:
        parsed = json.loads(raw)
    except ValueError:
        return None
    return parsed if isinstance(parsed, dict) else None
