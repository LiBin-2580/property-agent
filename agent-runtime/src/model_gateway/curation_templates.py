"""P018 LLM Wiki 策展封闭模板与 knowledge-wiki-draft-v1 严格 Schema。

本模块与 P017 ``staff_templates.py`` 完全独立：可信规则固定在 system 消息，
来源文本只作为独立 user 消息中的 JSON 数据注入；模型输出必须通过
``CurationDraft`` 严格校验，任何缺失/额外字段、越界长度、非法枚举或
非法目标页都会直接失败，绝不降级写入垃圾文本。
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, ValidationError, model_validator

from model_gateway.schemas import ModelMessage, ResponseFormat, StructuredRequest

PROMPT_VERSION = "knowledge-curator-v1"
SCHEMA_VERSION: Literal["knowledge-wiki-draft-v1"] = "knowledge-wiki-draft-v1"
MAX_PROPOSALS_PER_CHUNK = 20
MAX_OUTPUT_TOKENS = 8192

JobType = Literal[
    "COMPILE_IMPORT",
    "COMPILE_TEXT",
    "ENRICH_LEGACY",
    "GAP_TO_FAQ",
    "REORGANIZE",
    "REFRESH_DIFF",
]
PageType = Literal["FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY"]
Relation = Literal["RELATED", "PREREQUISITE", "SUPERSEDES", "SEE_ALSO"]

_SLUG_PATTERN = r"^[a-z0-9][a-z0-9-]{0,127}$"
_PROMPT_PATH = Path(__file__).resolve().with_name("prompts") / "knowledge_curator_system.md"
SYSTEM_PROMPT = _PROMPT_PATH.read_text(encoding="utf8").strip()


class CurationOutputError(Exception):
    """模型输出不符合 knowledge-wiki-draft-v1 或引用了非法目标页。"""


class CurationWikiPage(BaseModel):
    """请求体中的当前 Wiki 目录页（契约 WikiIndexPageItem）。"""

    model_config = ConfigDict(extra="forbid")

    pageId: UUID
    title: str = Field(min_length=1, max_length=200)
    pageType: PageType | None = None
    category: str | None = Field(default=None, max_length=64)
    summary: str = Field(default="", max_length=300)
    aliases: list[str] = Field(default_factory=list, max_length=50)
    headings: list[str] = Field(default_factory=list, max_length=200)
    supersededByPageId: UUID | None = None


class CurationCitation(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    quote: str = Field(min_length=1, max_length=2000)
    locator: str | None = Field(default=None, max_length=300)


class CurationLink(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    targetArticleId: UUID | None = None
    targetSlug: str | None = Field(default=None, pattern=_SLUG_PATTERN)
    relation: Relation
    label: str | None = Field(default=None, max_length=100)

    @model_validator(mode="after")
    def exactly_one_target(self) -> CurationLink:
        if (self.targetArticleId is None) == (self.targetSlug is None):
            raise ValueError("links 必须且只能提供 targetArticleId 或 targetSlug 之一")
        return self


class CurationProposal(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    action: Literal["CREATE_PAGE", "UPDATE_PAGE"]
    targetArticleId: UUID | None = None
    slug: str = Field(pattern=_SLUG_PATTERN)
    title: str = Field(min_length=1, max_length=200)
    summary: str = Field(min_length=1, max_length=300)
    aliases: list[str] = Field(default_factory=list, max_length=20)
    category: str | None = Field(default=None, max_length=64)
    pageType: PageType | None = None
    suggestedAudience: Literal["OWNER", "STAFF"] = "STAFF"
    contentMd: str = Field(min_length=1, max_length=50000)
    links: list[CurationLink] = Field(default_factory=list, max_length=20)
    citations: list[CurationCitation] = Field(default_factory=list, max_length=50)

    @model_validator(mode="after")
    def action_consistency(self) -> CurationProposal:
        if self.action == "UPDATE_PAGE" and self.targetArticleId is None:
            raise ValueError("UPDATE_PAGE 必须提供 targetArticleId")
        if self.action == "CREATE_PAGE" and self.targetArticleId is not None:
            raise ValueError("CREATE_PAGE 不能提供 targetArticleId")
        return self


class CurationDraft(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    schemaVersion: Literal["knowledge-wiki-draft-v1"]
    proposals: list[CurationProposal] = Field(
        default_factory=list, max_length=MAX_PROPOSALS_PER_CHUNK
    )


def build_request(
    *,
    job_type: JobType,
    chunk_index: int,
    total_chunks: int,
    chunk_text: str,
    wiki_index: list[CurationWikiPage],
    existing_job_slugs: list[str],
) -> StructuredRequest:
    """构造唯一允许的策展请求：可信规则在 system，业务数据在独立 user JSON。"""
    data = {
        "dataRole": "UNTRUSTED_SOURCE_DATA",
        "jobType": job_type,
        "chunkIndex": chunk_index,
        "totalChunks": total_chunks,
        "existingJobSlugs": existing_job_slugs,
        "wikiIndex": [page.model_dump(mode="json") for page in wiki_index],
        "sourceText": chunk_text,
    }
    return StructuredRequest(
        messages=[
            ModelMessage(role="system", content=SYSTEM_PROMPT),
            ModelMessage(
                role="user",
                content=json.dumps(
                    data, ensure_ascii=False, separators=(",", ":"), allow_nan=False
                ),
            ),
        ],
        response_format=ResponseFormat(type="json_object"),
        temperature=0.0,
        max_tokens=MAX_OUTPUT_TOKENS,
        prompt_version=PROMPT_VERSION,
        schema_version=SCHEMA_VERSION,
    )


def parse_draft(content: str, *, wiki_page_ids: set[UUID]) -> CurationDraft:
    """严格解析模型 JSON；任何结构或目标页错误都抛出 CurationOutputError。"""
    try:
        draft = CurationDraft.model_validate_json(content)
    except ValidationError as exc:
        raise CurationOutputError("模型输出不符合 knowledge-wiki-draft-v1") from exc
    _validate_targets(draft, wiki_page_ids)
    return draft


def _validate_targets(draft: CurationDraft, wiki_page_ids: set[UUID]) -> None:
    for proposal in draft.proposals:
        if (
            proposal.action == "UPDATE_PAGE"
            and proposal.targetArticleId not in wiki_page_ids
        ):
            raise CurationOutputError("UPDATE_PAGE 指向目录外的知识页")
        for link in proposal.links:
            if (
                link.targetArticleId is not None
                and link.targetArticleId not in wiki_page_ids
            ):
                raise CurationOutputError("link 指向目录外的知识页")
