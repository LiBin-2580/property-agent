"""P018 Phase 3 多 Agent 固定 Eval（mock 确定性回归，TEST-KB-013）。"""

from __future__ import annotations

import importlib.util
from pathlib import Path
from typing import Any

import pytest

_EVAL_SCRIPT = Path(__file__).resolve().parents[2] / "tests" / "agent_eval" / "p018_phase3_eval.py"
_SPEC = importlib.util.spec_from_file_location("p018_phase3_eval", _EVAL_SCRIPT)
assert _SPEC is not None and _SPEC.loader is not None
_MOD = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(_MOD)

ALL_PHASE3_CASES: list[dict[str, Any]] = _MOD.load_phase3_cases()


def test_phase3_eval_covers_repair_and_collection_scenarios() -> None:
    repair = [c for c in ALL_PHASE3_CASES if c["agent"] == "WORK_ORDER"]
    collection = [c for c in ALL_PHASE3_CASES if c["agent"] == "COLLECTION"]
    assert len(repair) >= 6
    assert len(collection) >= 5


@pytest.mark.asyncio
@pytest.mark.parametrize("case", ALL_PHASE3_CASES, ids=lambda c: c["id"])
async def test_phase3_multi_agent_eval_mock(case: dict[str, Any]) -> None:
    report = await _MOD.run_case(case)
    assert report["passed"], f"Phase 3 eval failed: {report}"
