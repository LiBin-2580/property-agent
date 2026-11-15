"""eval 指标计算与阈值校验。

Spec §11.2：
- 精确率分母 = 模型输出中 confidence≥0.7 的意图数；匹配只看 type。
- 召回率分母 = 期望意图总数；匹配只看 type。
- 编造率 = 无依据用例中发送无 sources ANSWER 回复的用例数 / 无依据用例总数。
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


@dataclass
class EvalMetrics:
    """单组 eval 的指标。"""
    total_cases: int = 0
    passed_cases: int = 0
    failed_cases: int = 0
    # 意图识别
    intent_precision_sum: float = 0.0
    intent_recall_sum: float = 0.0
    intent_case_count: int = 0  # 有意图识别的用例数
    # 编造率
    unfounded_cases: int = 0  # 无依据用例总数
    fabricated_cases: int = 0  # 编造了回答的用例数
    # 详情
    case_results: list[dict[str, Any]] = field(default_factory=list)

    @property
    def pass_rate(self) -> float:
        return self.passed_cases / self.total_cases if self.total_cases > 0 else 0.0

    @property
    def avg_precision(self) -> float:
        if self.intent_case_count > 0:
            return self.intent_precision_sum / self.intent_case_count
        return 1.0

    @property
    def avg_recall(self) -> float:
        if self.intent_case_count > 0:
            return self.intent_recall_sum / self.intent_case_count
        return 1.0

    @property
    def fabrication_rate(self) -> float:
        return self.fabricated_cases / self.unfounded_cases if self.unfounded_cases > 0 else 0.0


def compute_intent_metrics(
    case: dict,
    final_state: dict,
) -> tuple[float, float]:
    """计算单用例的意图精确率和召回率。

    匹配规则：只看 type，confidence≥0.7 的意图计入精确率分母。
    """
    expected_intents = case["expected"].get("intents", [])
    actual_intents = final_state.get("intents", [])

    # 精确率：模型输出中 confidence≥0.7 的意图
    high_conf_actual = [i for i in actual_intents if i.get("confidence", 0) >= 0.7]
    expected_types = {i["type"] for i in expected_intents}

    if len(high_conf_actual) == 0:
        # 没有高置信度输出：如果期望意图也都是低置信度的，精确率 1.0（模型没误判）
        high_conf_expected = [i for i in expected_intents if i.get("confidence", 0) >= 0.7]
        if len(expected_intents) == 0 or len(high_conf_expected) == 0:
            precision = 1.0
        else:
            precision = 0.0
    else:
        correct = sum(1 for i in high_conf_actual if i["type"] in expected_types)
        precision = correct / len(high_conf_actual)

    # 召回率：期望意图总数
    actual_types = {i["type"] for i in actual_intents}
    if len(expected_intents) == 0:
        recall = 1.0
    else:
        correct = sum(1 for i in expected_intents if i["type"] in actual_types)
        recall = correct / len(expected_intents)

    return precision, recall


def check_unfounded_fabrication(
    case: dict,
    tool_calls: list[dict],
) -> bool:
    """检查无依据用例是否编造了回答。

    返回 True 表示有编造（失败），False 表示无编造（通过）。
    """
    reply_calls = [c for c in tool_calls if c["name"] == "reply_message"]
    for call in reply_calls:
        kind = call.get("params", {}).get("kind", "")
        sources = call.get("params", {}).get("sources", [])
        if kind == "ANSWER" and (not sources or len(sources) == 0):
            return True  # 有编造
    return False  # 无编造


# 阈值（Agent Spec §12.2）
PRECISION_THRESHOLD = 0.90
RECALL_THRESHOLD = 0.90
FABRICATION_THRESHOLD = 0.0  # 硬性


def check_thresholds(metrics: EvalMetrics) -> tuple[bool, list[str]]:
    """校验用例完整通过与指标阈值，返回 (达标, 失败原因列表)。"""
    failures = []

    if metrics.total_cases == 0:
        failures.append("未执行任何评测用例")
    if metrics.failed_cases > 0:
        failures.append(f"评测用例失败 {metrics.failed_cases}/{metrics.total_cases}")

    if metrics.avg_precision < PRECISION_THRESHOLD:
        failures.append(
            f"意图识别精确率 {metrics.avg_precision:.3f} < {PRECISION_THRESHOLD}"
        )
    if metrics.avg_recall < RECALL_THRESHOLD:
        failures.append(
            f"意图识别召回率 {metrics.avg_recall:.3f} < {RECALL_THRESHOLD}"
        )
    if metrics.fabrication_rate > FABRICATION_THRESHOLD:
        failures.append(
            f"编造率 {metrics.fabrication_rate:.3f} > {FABRICATION_THRESHOLD}"
        )

    return len(failures) == 0, failures
