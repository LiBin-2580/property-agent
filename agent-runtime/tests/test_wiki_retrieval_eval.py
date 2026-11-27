"""P018 Ticket 07：Wiki 检索评测集与指标管线回归。"""

from __future__ import annotations

import asyncio
import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tests"))

from agent_eval.wiki_retrieval import harness  # noqa: E402

REQUIRED_TOPICS = {
    "缴费标准",
    "停车管理",
    "装修审批",
    "门禁办理",
    "报修流程",
    "宠物与快递",
}


def test_dataset_covers_required_topics_and_references() -> None:
    pages = harness.load_pages()
    questions = harness.load_questions()

    assert len(pages) == 30
    assert len(questions) >= 100
    assert sum(1 for q in questions if q["answerable"]) >= 80
    assert sum(1 for q in questions if not q["answerable"]) >= 10
    assert {q["topic"] for q in questions} >= REQUIRED_TOPICS

    page_ids = {page["pageId"] for page in pages}
    section_ids = {section["sectionId"] for page in pages for section in page["sections"]}
    question_ids = {q["id"] for q in questions}
    assert len(question_ids) == len(questions), "问题 id 必须唯一"

    for question in questions:
        assert question["question"].strip()
        if question["answerable"]:
            assert question["expectedPageId"] in page_ids
            assert question["expectedSectionId"] in section_ids
            acceptable = question.get("acceptablePageIds") or []
            assert question["expectedPageId"] in acceptable
            assert set(acceptable) <= page_ids
        else:
            assert question["expectedPageId"] is None
            assert question["expectGapReason"] in {"NO_MATCH", "INSUFFICIENT"}


def test_metrics_computation_isolates_recall_precision_and_faithfulness() -> None:
    cases = [
        {
            "id": "a",
            "answerable": True,
            "expectedPageId": "p1",
            "acceptablePageIds": ["p1", "p2"],
            "expectGapReason": None,
        },
        {
            "id": "b",
            "answerable": True,
            "expectedPageId": "p1",
            "acceptablePageIds": ["p1"],
            "expectGapReason": None,
        },
        {
            "id": "c",
            "answerable": False,
            "expectedPageId": None,
            "acceptablePageIds": [],
            "expectGapReason": "NO_MATCH",
        },
        {
            "id": "d",
            "answerable": True,
            "expectedPageId": "p1",
            "acceptablePageIds": ["p1"],
            "expectGapReason": None,
        },
    ]
    results = [
        harness.CaseResult(
            id="a",
            answerable=True,
            selected_pages=["p2", "p3"],
            reply_sources=[{"sectionId": "s1", "snippet": "真实章节"}],
            answer_content="根据规定，物业费为 2.8 元。",
            diagnostics={"deliveredSections": {"s1": "真实章节原文，物业费 2.8 元"}},
        ),
        harness.CaseResult(
            id="b",
            answerable=True,
            selected_pages=["p3", "p2"],
            reply_sources=[{"sectionId": "s1", "snippet": "不存在的摘录"}],
            answer_content="真实章节",
            diagnostics={"deliveredSections": {"s1": "真实章节原文"}},
        ),
        harness.CaseResult(id="c", answerable=False, gap_reason="NO_MATCH"),
        harness.CaseResult(
            id="d",
            answerable=True,
            selected_pages=["p1"],
            reply_sources=[{"sectionId": "s1", "snippet": "真实章节"}],
            answer_content="物业费为 9.9 元。",
            diagnostics={"deliveredSections": {"s1": "真实章节原文，物业费 2.8 元"}},
        ),
    ]

    metrics = harness.evaluate(results, cases)

    assert metrics.recall_at_3 == pytest.approx(2 / 3)  # a、d 命中，b 未命中
    assert metrics.precision_at_1 == pytest.approx(1 / 3)  # 仅 d 首选正确
    assert metrics.no_answer_rate == 1.0
    assert metrics.answered == 3
    assert metrics.faithfulness == pytest.approx(1 / 3)  # b snippet 不落地、d 凭空编造 9.9 元


def test_offline_baseline_runs_all_cases_and_keeps_evidence_grounded(tmp_path: Path) -> None:
    report_path = tmp_path / "wiki-retrieval.json"
    exit_code = asyncio.run(harness.run_eval("mock", json_report=str(report_path)))

    assert exit_code == 0
    report = json.loads(report_path.read_text(encoding="utf-8"))
    assert report["baseline_only"] is True
    assert report["threshold_met"] is None
    assert report["metrics"]["errors"] == 0
    assert report["dataset"]["questions"] == 107
    # 启发式基线只用于数据集/指标管线：要求明显高于随机，但不套用 ADR-024 门槛
    assert report["metrics"]["recallAt3"] >= 0.70
    assert report["metrics"]["faithfulness"] == 1.0
    assert report["metrics"]["noAnswerIdentification"] >= 0.80


def test_faithfulness_ignores_markdown_list_markers_but_still_catches_fabricated_numbers() -> None:
    cited = "业主须携带身份证；补办每张工本费20元；每户最多办理5张。"
    faithful_list = harness.CaseResult(
        id="list-ok",
        answerable=True,
        selected_pages=["p1"],
        reply_sources=[{"sectionId": "s1", "snippet": "补办每张工本费20元"}],
        answer_content=(
            "办理说明如下：\n\n1. 材料：携带身份证。\n2. 工本费：补办20元。\n3. 限额：每户最多5张。"
        ),
        diagnostics={"deliveredSections": {"s1": cited}},
    )
    fabricated_in_list = harness.CaseResult(
        id="list-bad",
        answerable=True,
        selected_pages=["p1"],
        reply_sources=[{"sectionId": "s1", "snippet": "补办每张工本费20元"}],
        answer_content="1. 材料：携带身份证。\n2. 工本费：补办99元。",
        diagnostics={"deliveredSections": {"s1": cited}},
    )

    assert harness._faithful(faithful_list) is True
    assert harness._missing_numbers(faithful_list) == []
    assert harness._faithful(fabricated_in_list) is False
    assert harness._missing_numbers(fabricated_in_list) == ["99"]


def test_live_mode_without_gateway_config_fails_closed(monkeypatch: pytest.MonkeyPatch) -> None:
    def _raise() -> None:
        raise RuntimeError("缺少模型网关配置")

    monkeypatch.setattr(harness.LiveModelGateway, "from_env", classmethod(lambda cls: _raise()))

    assert asyncio.run(harness.run_eval("live")) == 2
