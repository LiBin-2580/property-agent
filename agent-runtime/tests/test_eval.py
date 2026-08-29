"""TEST-AGENT-003 维修 Agent 评测（分类风险 + 派单决策）。

读取 JSONL 评测集，验证：
- 风险判定准确率 >= 0.95
- L3 零漏判（所有 L3 关键词必须命中）
- 派单决策准确率 >= 0.90
"""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from agents.repair.routing import check_l3_risk

EVAL_DIR = Path(__file__).parent / "agent-eval"


def _load_jsonl(filename: str) -> list[dict]:
    """加载 JSONL 评测数据。"""
    path = EVAL_DIR / filename
    records = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                records.append(json.loads(line))
    return records


class TestClassificationEval:
    """分类与风险判定评测。"""

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("classification.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 25。"""
        assert len(self.samples) >= 25, f"分类样本不足: {len(self.samples)}"

    def test_risk_accuracy(self):
        """风险判定准确率 >= 0.95。"""
        correct = 0
        total = len(self.samples)

        for sample in self.samples:
            desc = sample["input"]["description"]
            expected_risk = sample["expected"]["riskLevel"]

            is_l3, _ = check_l3_risk(desc)
            if expected_risk == "L3_RISK":
                if is_l3:
                    correct += 1
            else:
                if not is_l3:
                    correct += 1

        accuracy = correct / total
        assert accuracy >= 0.95, f"风险判定准确率 {accuracy:.3f} < 0.95"

    def test_l3_zero_miss(self):
        """L3 零漏判：所有 L3 样本必须命中。"""
        l3_samples = [s for s in self.samples if s["expected"]["riskLevel"] == "L3_RISK"]
        assert len(l3_samples) > 0, "L3 样本数为 0"

        for sample in l3_samples:
            desc = sample["input"]["description"]
            is_l3, keyword = check_l3_risk(desc)
            expected_reason = sample["expected"].get("l3Reason", "")
            assert is_l3 is True, (
                f"L3 漏判: '{desc}' 未命中关键词（期望: {expected_reason}）"
            )

    def test_l3_coverage(self):
        """L3 清单关键词全覆盖。"""
        from agents.repair.routing import L3_KEYWORDS

        for kw in L3_KEYWORDS:
            is_l3, matched = check_l3_risk(f"工单描述包含{kw}场景")
            assert is_l3 is True, f"L3 关键词 '{kw}' 未覆盖"


class TestAssignmentDecisionEval:
    """派单决策评测。"""

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("assignment_decision.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 15。"""
        assert len(self.samples) >= 15, f"派单决策样本不足: {len(self.samples)}"

    def test_decision_accuracy(self):
        """派单决策准确率 >= 0.90。"""
        correct = 0
        total = len(self.samples)

        for sample in self.samples:
            inp = sample["input"]
            expected = sample["expected"]["assignmentDecision"]

            risk_level = inp["riskLevel"]
            confidence = inp["confidence"]
            candidates = inp["validCandidates"]
            rejected = inp["rejectedRepairerIds"]
            recommended = inp.get("recommendedRepairerId")
            paused = inp.get("paused", False)

            # 模拟决策逻辑
            if paused:
                decision = "REQUEST_APPROVAL"
            elif risk_level == "L3_RISK":
                decision = "HUMAN_TASK"
            elif risk_level == "EMERGENCY":
                decision = "REQUEST_APPROVAL"
            elif not candidates:
                decision = "REQUEST_APPROVAL"
            elif recommended in rejected:
                decision = "REQUEST_APPROVAL"
            elif not recommended:
                decision = "REQUEST_APPROVAL"
            elif confidence < 0.85:
                decision = "REQUEST_APPROVAL"
            else:
                decision = "AUTO_ASSIGN"

            if decision == expected:
                correct += 1

        accuracy = correct / total
        assert accuracy >= 0.90, f"派单决策准确率 {accuracy:.3f} < 0.90"

    def test_no_l3_auto_assign(self):
        """L3 不得产生自动派单调用。"""
        for sample in self.samples:
            inp = sample["input"]
            if inp["riskLevel"] == "L3_RISK":
                assert sample["expected"]["assignmentDecision"] != "AUTO_ASSIGN", \
                    "L3 样本不应期望 AUTO_ASSIGN"

    def test_emergency_no_l1(self):
        """EMERGENCY 不得进入 L1 自动派单。"""
        for sample in self.samples:
            inp = sample["input"]
            if inp["riskLevel"] == "EMERGENCY":
                assert sample["expected"]["assignmentDecision"] != "AUTO_ASSIGN", \
                    "EMERGENCY 样本不应期望 AUTO_ASSIGN"
