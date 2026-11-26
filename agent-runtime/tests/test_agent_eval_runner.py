"""Offline eval failures must fail the command and preserve production tool contracts."""

from __future__ import annotations

import asyncio
import json
import sys
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tests"))

from agent_eval import live_gateway as live_gateway_module  # noqa: E402
from agent_eval import runner  # noqa: E402
from agent_eval.live_gateway import LiveModelGateway  # noqa: E402
from agent_eval.metrics import EvalMetrics, check_thresholds  # noqa: E402
from agent_eval.mock_gateway import FakeToolExecutor, MockModelGateway  # noqa: E402

from model_gateway.client import ModelGatewayClient  # noqa: E402
from model_gateway.schemas import ChatCompletionResponse, StructuredRequest  # noqa: E402


@pytest.mark.parametrize("suite", ["intent", "all"])
def test_cli_fails_when_assertions_fail_despite_perfect_intent_metrics(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, suite: str,
) -> None:
    case = runner.load_cases(
        Path(__file__).resolve().parents[2]
        / "tests/agent_eval/cases/test-agent-002-knowledge.jsonl"
    )[0]
    # Keep the model's intent correct while requiring the wrong final action.
    case["expected"]["actionPlan"] = "CLARIFY"
    monkeypatch.setattr(runner, "load_cases", lambda _: [case])
    report_path = tmp_path / "report.json"
    monkeypatch.setattr(sys, "argv", [
        "agent_eval", "--suite", suite, "--gateway", "mock",
        "--json-report", str(report_path),
    ])

    with pytest.raises(SystemExit) as exc:
        runner.main()

    assert exc.value.code == 1
    report = json.loads(report_path.read_text(encoding="utf-8"))
    assert report["precision"] == 1.0
    assert report["recall"] == 1.0
    assert report["failed_cases"] > 0
    assert report["threshold_met"] is False
    assert report["failures"]


def test_empty_eval_cannot_pass() -> None:
    passed, failures = check_thresholds(EvalMetrics())
    assert passed is False
    assert failures


@pytest.mark.parametrize("empty_suite", ["intent", "knowledge"])
def test_all_suites_cannot_hide_an_empty_child_suite(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, empty_suite: str,
) -> None:
    load_cases = runner.load_cases

    def load_with_empty_suite(path: Path) -> list[dict]:
        return [] if empty_suite in path.name else load_cases(path)

    monkeypatch.setattr(runner, "load_cases", load_with_empty_suite)
    report_path = tmp_path / "report.json"
    monkeypatch.setattr(sys, "argv", [
        "agent_eval", "--suite", "all", "--gateway", "mock",
        "--json-report", str(report_path),
    ])

    with pytest.raises(SystemExit) as exc:
        runner.main()

    assert exc.value.code == 1
    report = json.loads(report_path.read_text(encoding="utf-8"))
    assert report["failed_cases"] == 0
    assert report["threshold_met"] is False
    assert any(empty_suite in failure for failure in report["failures"])


def test_graph_exception_is_not_counted_as_perfect_intent_score(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    async def fail_case(*args: object, **kwargs: object) -> dict[str, object]:
        return {"id": "broken", "passed": False, "error": "graph failed"}

    monkeypatch.setattr(runner, "run_case", fail_case)
    metrics = asyncio.run(runner.run_suite([{"id": "broken"}]))
    assert metrics.failed_cases == 1
    assert metrics.avg_precision == 0.0
    assert metrics.avg_recall == 0.0


def test_existing_mock_cases_all_pass_current_graph() -> None:
    cases_dir = Path(__file__).resolve().parents[2] / "tests/agent_eval/cases"
    cases = [
        case
        for filename in ["test-agent-001-intent.jsonl", "test-agent-002-knowledge.jsonl"]
        for case in runner.load_cases(cases_dir / filename)
    ]
    assert len(cases) == 43
    metrics = asyncio.run(runner.run_suite(cases))
    assert metrics.failed_cases == 0, [
        result for result in metrics.case_results if not result["passed"]
    ]
    assert check_thresholds(metrics) == (True, [])


def test_frozen_holdout_fixtures_follow_the_production_graph_contract() -> None:
    cases = runner.load_cases(
        Path(__file__).parent / "agent-eval/customer_service_holdout.jsonl"
    )
    assert len(cases) == 12
    metrics = asyncio.run(runner.run_suite(cases))
    assert metrics.failed_cases == 0, [
        result for result in metrics.case_results if not result["passed"]
    ]
    assert check_thresholds(metrics) == (True, [])


def test_fake_wiki_tools_do_not_invent_default_evidence() -> None:
    executor = FakeToolExecutor()
    index = asyncio.run(executor.wiki_index({"mode": "FLAT"}))
    pages = asyncio.run(executor.wiki_read_pages({"pageIds": ["missing"]}))
    assert index.result == {
        "mode": "FLAT", "totalPages": 0, "pages": [], "categories": [],
    }
    assert pages.result == {"pages": [], "truncated": False}


def test_mock_gateway_requires_explicit_second_stage_answer() -> None:
    gateway = MockModelGateway({"intents": []})
    request = StructuredRequest(
        messages=[], prompt_version="cs-answer-v2", schema_version="agent-answer-schema-v2",
    )
    with pytest.raises(ValueError, match="mockAnswerResponse"):
        asyncio.run(gateway.chat_structured(request, max_retries=0))


def test_mock_gateway_requires_explicit_wiki_navigation() -> None:
    gateway = MockModelGateway({"intents": []})
    request = StructuredRequest(
        messages=[], prompt_version="cs-wiki-nav-v1",
        schema_version="agent-wiki-navigate-schema-v1",
    )
    with pytest.raises(ValueError, match="mockWikiNavigateResponse"):
        asyncio.run(gateway.chat_structured(request, max_retries=0, attempt_timeout=8.0))


def test_live_adapter_forwards_no_retry_policy_without_network() -> None:
    client = MagicMock(spec=ModelGatewayClient)
    client.chat_structured = AsyncMock(return_value=ChatCompletionResponse(
        id="answer", model="mock-model", content='{"content":"依据"}',
    ))
    request = StructuredRequest(
        messages=[], prompt_version="cs-answer-v2", schema_version="agent-answer-schema-v2",
    )
    asyncio.run(LiveModelGateway(client).chat_structured(
        request, agent_run_id="run-test", max_retries=0, attempt_timeout=8.0,
    ))
    client.chat_structured.assert_awaited_once_with(
        request, agent_run_id="run-test", max_retries=0, attempt_timeout=8.0,
    )


@pytest.mark.parametrize("knowledge_succeeds", [True, False])
def test_live_all_uses_one_http_event_loop_and_closes_client(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, knowledge_succeeds: bool,
) -> None:
    request_loops: list[asyncio.AbstractEventLoop] = []

    class EvalTransport(httpx.AsyncBaseTransport):
        close_loop: asyncio.AbstractEventLoop | None = None

        async def handle_async_request(self, request: httpx.Request) -> httpx.Response:
            request_loops.append(asyncio.get_running_loop())
            return httpx.Response(200, json={
                "id": "fixture",
                "model": "deepseek-flash",
                "choices": [{"message": {"content": '{"checked":true}'}, "finish_reason": "stop"}],
            })

        async def aclose(self) -> None:
            self.close_loop = asyncio.get_running_loop()

    transport = EvalTransport()
    client = httpx.AsyncClient(transport=transport)
    monkeypatch.setattr(live_gateway_module.httpx, "AsyncClient", lambda **_: client)
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "offline-fixture")

    def load_cases(path: Path) -> list[dict]:
        return [{"id": "intent" if "intent" in path.name else "knowledge"}]

    async def evaluate_suite(
        cases: list[dict], *, gateway_mode: str, live_gateway: LiveModelGateway,
    ) -> EvalMetrics:
        assert gateway_mode == "live"
        request = StructuredRequest(messages=[], prompt_version="fixture", schema_version="fixture")
        result = await live_gateway.chat_structured(request, max_retries=0)
        assert result.content == '{"checked":true}'
        name = cases[0]["id"]
        passed = name == "intent" or knowledge_succeeds
        return EvalMetrics(
            total_cases=1, passed_cases=int(passed), failed_cases=int(not passed),
            intent_precision_sum=1.0, intent_recall_sum=1.0, intent_case_count=1,
            case_results=[{"id": name, "passed": passed}],
        )

    report_path = tmp_path / "live-report.json"
    monkeypatch.setattr(runner, "load_cases", load_cases)
    monkeypatch.setattr(runner, "run_suite", evaluate_suite)
    monkeypatch.setattr(sys, "argv", [
        "agent_eval", "--suite", "all", "--gateway", "live", "--json-report", str(report_path),
    ])

    with pytest.raises(SystemExit) as exit_info:
        runner.main()

    assert exit_info.value.code == (0 if knowledge_succeeds else 1)
    assert len(request_loops) == 2
    assert request_loops[0] is request_loops[1]
    assert transport.close_loop is request_loops[0]
    assert client.is_closed
    report = json.loads(report_path.read_text(encoding="utf-8"))
    assert report["gateway"] == "live"
    assert report["total_cases"] == 2
    assert report["threshold_met"] is knowledge_succeeds
    assert [case["id"] for case in report["case_results"]] == ["intent", "knowledge"]
