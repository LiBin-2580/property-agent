"""P018 Phase 2 T02：检索调试沙盒无状态 Python 端点、防幻觉校验与独立故障域。"""

from __future__ import annotations

import json
import uuid

import httpx
from fastapi.testclient import TestClient

from main import create_app
from model_gateway.client import ModelGatewayClient
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

SECRET = "knowledge-sandbox-test-secret"
NAV_PATH = "/internal/runtime/knowledge/sandbox-navigate"
COMPOSE_PATH = "/internal/runtime/knowledge/sandbox-compose"
PAGE_ID = "00000000-0000-4000-8000-000000000101"
VERSION_ID = "00000000-0000-4000-8000-000000000202"
SECTION_ID = "00000000-0000-4000-8000-000000000303"


def _make_client(payload: dict[str, object]) -> ModelGatewayClient:
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "id": "chatcmpl-sandbox",
                "model": "deepseek-flash",
                "choices": [
                    {
                        "message": {"role": "assistant", "content": json.dumps(payload)},
                        "finish_reason": "stop",
                    }
                ],
                "usage": {"prompt_tokens": 100, "completion_tokens": 40},
            },
        )

    return ModelGatewayClient(
        httpx.AsyncClient(transport=httpx.MockTransport(handler)),
        base_url="https://api.deepseek.com",
        api_key="synthetic-key",
        model="deepseek-flash",
        rate_limit_capacity=10,
        rate_limit_refill=10.0,
    )


def _post_signed(
    client: TestClient,
    path: str,
    body: dict[str, object],
    *,
    service_id: str = "java-api",
):
    raw = json.dumps(body).encode("utf-8")
    headers = sign_headers(
        method="POST",
        path=path,
        body=raw,
        service_id=service_id,
        secret=SECRET,
        nonce=str(uuid.uuid4()),
    )
    headers["Content-Type"] = "application/json"
    return client.post(path, content=raw, headers=headers)


def _app_with(payload: dict[str, object]) -> tuple[TestClient, ModelGatewayClient]:
    gateway = _make_client(payload)
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    app.state.model_gateway_client = gateway
    return TestClient(app), gateway


def test_sandbox_navigate_select_pages_and_blocks_out_of_catalog_id() -> None:
    nav_body = {
        "stage": "SELECT_PAGES",
        "question": "停车费每月多少钱",
        "catalog": [
            {
                "pageId": PAGE_ID,
                "title": "停车收费说明",
                "pageType": "FAQ",
                "category": "停车",
                "summary": "地上 150 元/月，地下 300 元/月。",
                "aliases": ["车位费"],
                "headings": ["收费标准"],
                "supersededByPageId": None,
            }
        ],
    }

    ok_client, gateway = _app_with(
        {"matchStatus": "MATCHED", "selectedPageIds": [PAGE_ID], "reason": "命中停车收费说明"}
    )
    res = _post_signed(ok_client, NAV_PATH, nav_body)
    assert res.status_code == 200
    data = res.json()
    assert data["matchStatus"] == "MATCHED"
    assert data["selectedPageIds"] == [PAGE_ID]
    assert data["reason"] == "命中停车收费说明"
    # 独立故障域：在线业务桶满额未被消耗，消耗发生在独立策展/沙盒桶
    assert gateway._business_policy[0]._tokens == 10.0
    assert gateway._curation_bucket._tokens < 10.0

    # 目录外 pageId 被防幻觉校验拦截为 NO_MATCH
    forged_client, _ = _app_with(
        {
            "matchStatus": "MATCHED",
            "selectedPageIds": ["00000000-0000-4000-8000-999999999999"],
            "reason": "",
        }
    )
    forged_res = _post_signed(forged_client, NAV_PATH, nav_body)
    assert forged_res.status_code == 200
    assert forged_res.json()["matchStatus"] == "NO_MATCH"
    assert forged_res.json()["selectedPageIds"] == []


def test_sandbox_navigate_select_categories() -> None:
    client, _ = _app_with({"selectedCategories": ["停车"]})
    res = _post_signed(
        client,
        NAV_PATH,
        {
            "stage": "SELECT_CATEGORIES",
            "question": "停车怎么缴费",
            "categories": [
                {"category": "停车", "pageCount": 12, "sampleTitles": ["停车收费说明"]},
                {"category": "装修", "pageCount": 5, "sampleTitles": ["装修申请"]},
            ],
        },
    )
    assert res.status_code == 200
    assert res.json()["matchStatus"] == "MATCHED"
    assert res.json()["selectedCategories"] == ["停车"]


def test_sandbox_compose_slices_real_snippet_and_blocks_forged_section() -> None:
    long_content = "地下车位月租 300 元，地上车位 150 元。" + "补充说明" * 120
    compose_body = {
        "question": "地下车位多少钱",
        "pages": [
            {
                "pageId": PAGE_ID,
                "versionId": VERSION_ID,
                "title": "停车收费说明",
                "category": "停车",
                "sections": [
                    {
                        "sectionId": SECTION_ID,
                        "versionId": VERSION_ID,
                        "articleId": PAGE_ID,
                        "anchor": "sec-1",
                        "heading": "收费标准",
                        "headingPath": ["收费标准"],
                        "content": long_content,
                    }
                ],
                "linkedHints": [],
            }
        ],
    }

    ok_client, _ = _app_with(
        {
            "evidenceSufficiency": "SUFFICIENT",
            "content": "地下车位月租为 300 元。",
            "usedSectionIds": [SECTION_ID],
        }
    )
    res = _post_signed(ok_client, COMPOSE_PATH, compose_body)
    assert res.status_code == 200
    data = res.json()
    assert data["evidenceSufficiency"] == "SUFFICIENT"
    assert data["content"] == "地下车位月租为 300 元。"
    assert len(data["sources"]) == 1
    assert data["sources"][0]["sectionId"] == SECTION_ID
    assert data["sources"][0]["reference"] == f"knowledge:{PAGE_ID}#sec-1"
    assert len(data["sources"][0]["snippet"]) == 300
    assert data["sources"][0]["snippet"].startswith("地下车位月租 300 元")

    # 伪造 sectionId → INSUFFICIENT，sources 必须为空
    forged_client, _ = _app_with(
        {
            "evidenceSufficiency": "SUFFICIENT",
            "content": "伪造回答",
            "usedSectionIds": ["00000000-0000-4000-8000-ffffffffffff"],
        }
    )
    forged_res = _post_signed(forged_client, COMPOSE_PATH, compose_body)
    assert forged_res.status_code == 200
    assert forged_res.json()["evidenceSufficiency"] == "INSUFFICIENT"
    assert forged_res.json()["sources"] == []

    # 缺 evidenceSufficiency 字段 → 502 INVALID_MODEL_OUTPUT
    bad_client, _ = _app_with({"content": "缺少字段"})
    bad_res = _post_signed(bad_client, COMPOSE_PATH, compose_body)
    assert bad_res.status_code == 502
    assert bad_res.json()["code"] == "INVALID_MODEL_OUTPUT"


def test_sandbox_rejects_non_java_caller_and_unsigned_request() -> None:
    client, _ = _app_with({"matchStatus": "NO_MATCH", "selectedPageIds": []})
    body = {
        "stage": "SELECT_PAGES",
        "question": "测试",
        "catalog": [
            {
                "pageId": PAGE_ID,
                "title": "标题",
                "pageType": "FAQ",
                "category": "分类",
                "summary": "摘要",
                "aliases": [],
                "headings": [],
                "supersededByPageId": None,
            }
        ],
    }
    assert client.post(NAV_PATH, json=body).status_code == 401
    assert _post_signed(client, NAV_PATH, body, service_id="other-svc").status_code == 401
    assert _post_signed(client, NAV_PATH, body, service_id="agent-runtime").status_code == 403


def test_sandbox_navigate_select_internal_pages_caps_at_two_and_uses_curation_domain() -> None:
    p1 = "00000000-0000-4000-8000-000000000101"
    p2 = "00000000-0000-4000-8000-000000000102"
    p3 = "00000000-0000-4000-8000-000000000103"
    nav_body = {
        "stage": "SELECT_INTERNAL_PAGES",
        "audience": "REPAIR",
        "question": "3号楼电梯异响排查",
        "catalog": [
            {
                "pageId": p1,
                "title": "电梯排查 SOP",
                "pageType": "SOP",
                "category": "电梯",
                "summary": "电梯异响处理",
            },
            {
                "pageId": p2,
                "title": "派单规范",
                "pageType": "SOP",
                "category": "维修",
                "summary": "派单说明",
            },
            {
                "pageId": p3,
                "title": "门禁维修",
                "pageType": "SOP",
                "category": "门禁",
                "summary": "门禁说明",
            },
        ],
    }
    client, gateway = _app_with(
        {
            "matchStatus": "MATCHED",
            "selectedPageIds": [p1, p2, p3, "00000000-0000-4000-8000-999999999999"],
            "reason": "命中电梯与派单 SOP",
        }
    )
    res = _post_signed(client, NAV_PATH, nav_body)
    assert res.status_code == 200
    data = res.json()
    assert data["stage"] == "SELECT_INTERNAL_PAGES"
    assert data["matchStatus"] == "MATCHED"
    assert data["selectedPageIds"] == [p1, p2]
    assert data["promptVersion"] == "internal-wiki-nav-v1"
    assert gateway._business_policy[0]._tokens == 10.0
    assert gateway._curation_bucket._tokens < 10.0

    # SELECT_INTERNAL_PAGES 必须指定 REPAIR 或 COLLECTION，拒绝 OWNER 或缺失 audience
    bad_owner = _post_signed(client, NAV_PATH, {**nav_body, "audience": "OWNER"})
    assert bad_owner.status_code == 422
    no_audience = {k: v for k, v in nav_body.items() if k != "audience"}
    bad_none = _post_signed(client, NAV_PATH, no_audience)
    assert bad_none.status_code == 422
