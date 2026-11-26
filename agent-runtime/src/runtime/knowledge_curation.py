"""P018 分块策展内部端点：serviceAuth + 独立模型故障域 + 严格 Schema。

Java 后台策展 Worker 持 90 秒可续约租约逐块调用；本端点只返回
``knowledge-wiki-draft-v1`` 提案，不写业务库、不发布。
"""

from __future__ import annotations

from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field, model_validator

from model_gateway.client import (
    CURATION_HTTP_TIMEOUT_SECONDS,
    ModelGatewayClient,
    ModelGatewayError,
)
from model_gateway.curation_templates import (
    PROMPT_VERSION,
    SCHEMA_VERSION,
    CurationOutputError,
    CurationProposal,
    CurationWikiPage,
    JobType,
    build_request,
    parse_draft,
)
from runtime.staff_model_error import model_failure_response
from service_auth.verifier import VerifiedServiceRequest

router = APIRouter(prefix="/internal/runtime/knowledge", tags=["runtime"])

_MAX_WIKI_PAGES = 150
_MAX_EXISTING_SLUGS = 500


class CurateChunkRequest(BaseModel):
    """契约 KnowledgeCurateChunkRequest；额外字段直接拒绝。"""

    model_config = ConfigDict(extra="forbid")

    jobId: UUID
    jobType: JobType
    chunkIndex: int = Field(ge=0)
    totalChunks: int = Field(ge=1)
    chunkText: str = Field(min_length=1, max_length=12000)
    wikiIndex: list[CurationWikiPage] = Field(default_factory=list, max_length=_MAX_WIKI_PAGES)
    existingJobSlugs: list[str] = Field(
        default_factory=list, max_length=_MAX_EXISTING_SLUGS
    )

    @model_validator(mode="after")
    def chunk_within_job(self) -> CurateChunkRequest:
        if self.chunkIndex >= self.totalChunks:
            raise ValueError("chunkIndex 必须小于 totalChunks")
        return self


class CurateChunkResponse(BaseModel):
    schemaVersion: Literal["knowledge-wiki-draft-v1"]
    modelId: str
    promptVersion: str
    proposals: list[CurationProposal]


def _gateway_client(request: Request) -> ModelGatewayClient | None:
    client = getattr(request.app.state, "model_gateway_client", None)
    return client if isinstance(client, ModelGatewayClient) else None


@router.post(
    "/curate-chunk",
    operation_id="curateKnowledgeChunk",
    response_model=CurateChunkResponse,
    response_model_exclude_none=True,
)
async def curate_knowledge_chunk(
    request: Request, body: CurateChunkRequest
) -> CurateChunkResponse | JSONResponse:
    """Generate one strict Wiki draft proposal chunk for the Java worker."""
    verified: VerifiedServiceRequest | None = getattr(
        request.state, "verified_service_request", None
    )
    if verified is None or verified.service_id != "java-api":
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    client = _gateway_client(request)
    if client is None:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)
    template = build_request(
        job_type=body.jobType,
        chunk_index=body.chunkIndex,
        total_chunks=body.totalChunks,
        chunk_text=body.chunkText,
        wiki_index=body.wikiIndex,
        existing_job_slugs=body.existingJobSlugs,
    )
    try:
        completion = await client.chat_curation(
            template, http_timeout=CURATION_HTTP_TIMEOUT_SECONDS
        )
    except ModelGatewayError as exc:
        return model_failure_response(exc)
    try:
        draft = parse_draft(
            completion.content, wiki_page_ids={page.pageId for page in body.wikiIndex}
        )
    except CurationOutputError:
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)
    return CurateChunkResponse(
        schemaVersion=SCHEMA_VERSION,
        modelId=client.deployed_model,
        promptVersion=PROMPT_VERSION,
        proposals=draft.proposals,
    )
