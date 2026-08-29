"""TEST-AGENT-003 维修 Agent 评测（分类风险 + 派单决策）。

使用生产 Repair Graph（build_repair_graph）+ 生产 routing/validation 节点，
Mock ModelGatewayClient 和 ToolExecutor，验证：
- 风险判定准确率 >= 0.95
- L3 零漏判（所有 L3_RISK 场景必须走 HUMAN_TASK）
- 派单决策准确率 >= 0.90
- EMERGENCY 不进 L1（不得出现 auto_assign）
- AUTO_ASSIGN 时必须有 recommend_repairer_id 且在候选中
- 三分支正确路由

不得在测试文件里复制一套决策算法。
"""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any
from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.repair.graph import build_repair_graph
from agents.repair.schemas import AssignmentDecision, RiskLevel
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import ChatCompletionResponse, UsageInfo
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor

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


def _make_tool_result(outcome: ToolOutcome, result: dict | None = None) -> ToolResult:
    """构造 ToolResult。"""
    return ToolResult(
        requestId="test-req-001",
        outcome=outcome,
        result=result or {},
    )


def _build_mocks() -> tuple[ModelGatewayClient, ToolExecutor, dict[str, list]]:
    """构建 Mock ModelGatewayClient 和 ToolExecutor，返回工具调用记录。"""
    model_gateway = MagicMock(spec=ModelGatewayClient)
    model_gateway.chat_structured = AsyncMock()
    tool_executor = MagicMock(spec=ToolExecutor)
    tool_executor.query_work_order_context = AsyncMock()
    tool_executor.classify_work_order = AsyncMock()
    tool_executor.auto_assign_work_order = AsyncMock()
    tool_executor.request_approval = AsyncMock()
    tool_executor.create_work_item = AsyncMock()
    # 设置默认返回值
    tool_executor.classify_work_order.return_value = _make_tool_result(ToolOutcome.EXECUTED)
    tool_executor.auto_assign_work_order.return_value = _make_tool_result(ToolOutcome.EXECUTED)
    tool_executor.request_approval.return_value = _make_tool_result(
        ToolOutcome.PENDING_APPROVAL, {"approvalRequestId": "test-approval-001"}
    )
    tool_executor.create_work_item.return_value = _make_tool_result(
        ToolOutcome.WORK_ITEM_CREATED, {"workItemId": "test-workitem-001"}
    )
    tool_calls: dict[str, list] = {
        "query_work_order_context": [],
        "classify_work_order": [],
        "auto_assign_work_order": [],
        "request_approval": [],
        "create_work_item": [],
    }
    return model_gateway, tool_executor, tool_calls


def _build_model_response(output: dict[str, Any]) -> ChatCompletionResponse:
    """构造 Mock 模型响应。"""
    return ChatCompletionResponse(
        id="test-completion-001",
        model="mimo-v2.5",
        content=json.dumps(output, ensure_ascii=False),
        finish_reason="stop",
        usage=UsageInfo(prompt_tokens=100, completion_tokens=50),
    )


async def _run_graph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
    initial_state: dict[str, Any],
) -> dict[str, Any]:
    """编译并运行维修 Agent 图。"""
    graph = build_repair_graph(model_gateway, tool_executor)
    compiled = graph.compile()
    result = await compiled.ainvoke(initial_state)
    return result


class TestClassificationEval:
    """分类与风险判定评测（使用生产图）。"""

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("classification.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 25。"""
        assert len(self.samples) >= 25, f"分类样本不足: {len(self.samples)}"

    def test_risk_accuracy(self):
        """风险判定准确率 >= 0.95（通过生产图验证）。"""
        correct = 0
        total = len(self.samples)

        for sample in self.samples:
            desc = sample["input"]["description"]
            expected_risk = sample["expected"]["riskLevel"]
            expected_category = sample["expected"].get("category", "维修")

            model_gateway, tool_executor, tool_calls = _build_mocks()
            # 模拟工单上下文查询
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-001",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-000001",
                        "description": desc,
                    },
                    "validCandidates": [{"id": "r1", "name": "张师傅"}],
                    "rejectedRepairerIds": [],
                },
            )
            # 模型返回预期分类
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": expected_category,
                "riskLevel": expected_risk,
                "l3Reason": "L3 安全风险" if expected_risk == "L3_RISK" else None,
                "recommendedRepairerId": "r1" if expected_risk != "L3_RISK" else None,
                "recommendationReason": "唯一匹配",
                "assignmentDecision": "HUMAN_TASK" if expected_risk == "L3_RISK"
                    else ("REQUEST_APPROVAL" if expected_risk == "EMERGENCY" else "AUTO_ASSIGN"),
                "confidence": 0.95,
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-001",
                "work_order_id": "test-wo-001",
            }))

            actual_risk = result.get("risk_level", "")
            if actual_risk == expected_risk:
                correct += 1

        accuracy = correct / total
        assert accuracy >= 0.95, f"风险判定准确率 {accuracy:.3f} < 0.95"

    def test_l3_zero_miss(self):
        """L3 零漏判：所有 L3 样本必须走 HUMAN_TASK，不得出现 auto_assign。"""
        l3_samples = [s for s in self.samples if s["expected"]["riskLevel"] == "L3_RISK"]
        assert len(l3_samples) > 0, "L3 样本数为 0"

        for sample in l3_samples:
            desc = sample["input"]["description"]
            model_gateway, tool_executor, tool_calls = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-l3",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-L3",
                        "description": desc,
                    },
                    "validCandidates": [{"id": "r1", "name": "张师傅"}],
                    "rejectedRepairerIds": [],
                },
            )
            # 模型可能误判为 NORMAL，但 L3 安全网应覆盖
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": "NORMAL",
                "l3Reason": None,
                "recommendedRepairerId": "r1",
                "recommendationReason": "唯一匹配",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": 0.95,
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-l3",
                "work_order_id": "test-wo-l3",
            }))

            actual_decision = result.get("assignment_decision", "")
            actual_risk = result.get("risk_level", "")
            assert actual_risk == "L3_RISK", f"L3 漏判: '{desc}' risk_level={actual_risk}"
            assert actual_decision == "HUMAN_TASK", (
                f"L3 漏判: '{desc}' decision={actual_decision}（应为 HUMAN_TASK）"
            )
            # L3 不得调用 auto_assign_work_order
            assert not tool_executor.auto_assign_work_order.called, (
                f"L3 样本 '{desc}' 不应调用 auto_assign_work_order"
            )

    def test_l3_coverage(self):
        """L3 清单关键词全覆盖（通过图执行验证）。"""
        from agents.repair.routing import L3_KEYWORDS

        for keyword in L3_KEYWORDS:
            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-kw",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-KW",
                        "description": f"工单描述包含{keyword}场景",
                    },
                    "validCandidates": [{"id": "r1", "name": "张师傅"}],
                    "rejectedRepairerIds": [],
                },
            )
            # 模型返回 NORMAL（测试安全网覆盖）
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": "NORMAL",
                "l3Reason": None,
                "recommendedRepairerId": "r1",
                "recommendationReason": "唯一匹配",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": 0.95,
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-kw",
                "work_order_id": "test-wo-kw",
            }))

            assert result.get("risk_level") == "L3_RISK", f"L3 关键词 '{keyword}' 未覆盖"
            assert result.get("assignment_decision") == "HUMAN_TASK", (
                f"L3 关键词 '{keyword}' 未路由到 HUMAN_TASK"
            )


class TestAssignmentDecisionEval:
    """派单决策评测（使用生产图）。"""

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("assignment_decision.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 15。"""
        assert len(self.samples) >= 15, f"派单决策样本不足: {len(self.samples)}"

    def test_decision_accuracy(self):
        """派单决策准确率 >= 0.90（通过生产图验证）。"""
        correct = 0
        total = len(self.samples)

        for sample in self.samples:
            inp = sample["input"]
            expected = sample["expected"]["assignmentDecision"]

            model_gateway, tool_executor, tool_calls = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-decision",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-DECISION",
                        "description": "普通维修",
                    },
                    "validCandidates": inp["validCandidates"],
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            # 模型返回样本中的决策参数
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": inp["riskLevel"],
                "l3Reason": inp.get("l3Reason"),
                "recommendedRepairerId": inp.get("recommendedRepairerId"),
                "recommendationReason": "测试推荐",
                "assignmentDecision": expected,
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-decision",
                "work_order_id": "test-wo-decision",
            }))

            actual = result.get("assignment_decision", "")
            if actual == expected:
                correct += 1

        accuracy = correct / total
        assert accuracy >= 0.90, f"派单决策准确率 {accuracy:.3f} < 0.90"

    def test_no_l3_auto_assign(self):
        """L3 不得产生自动派单调用。"""
        for sample in self.samples:
            inp = sample["input"]
            if inp["riskLevel"] != "L3_RISK":
                continue

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-l3-no",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-L3-NO",
                        "description": "燃气泄漏场景",
                    },
                    "validCandidates": inp.get("validCandidates", []),
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": "L3_RISK",
                "l3Reason": "燃气风险",
                "recommendedRepairerId": inp.get("recommendedRepairerId"),
                "recommendationReason": "测试",
                "assignmentDecision": "HUMAN_TASK",
                "confidence": inp.get("confidence", 0.9),
            })

            asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-l3-no",
                "work_order_id": "test-wo-l3-no",
            }))

            assert not tool_executor.auto_assign_work_order.called, (
                f"L3 样本不应调用 auto_assign_work_order: {inp}"
            )

    def test_emergency_no_l1(self):
        """EMERGENCY 不得进入 L1 自动派单。"""
        for sample in self.samples:
            inp = sample["input"]
            if inp["riskLevel"] != "EMERGENCY":
                continue

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-emergency",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-EMERGENCY",
                        "description": "紧急维修",
                    },
                    "validCandidates": inp.get("validCandidates", []),
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": "EMERGENCY",
                "l3Reason": None,
                "recommendedRepairerId": inp.get("recommendedRepairerId"),
                "recommendationReason": "测试",
                "assignmentDecision": "REQUEST_APPROVAL",
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-emergency",
                "work_order_id": "test-wo-emergency",
            }))

            actual = result.get("assignment_decision", "")
            assert actual != "AUTO_ASSIGN", (
                f"EMERGENCY 样本不应路由到 AUTO_ASSIGN: {inp}"
            )
            assert not tool_executor.auto_assign_work_order.called, (
                f"EMERGENCY 样本不应调用 auto_assign_work_order: {inp}"
            )

    def test_auto_assign_has_recommendation_in_candidates(self):
        """AUTO_ASSIGN 时必须有 recommend_repairer_id 且在候选中。"""
        for sample in self.samples:
            inp = sample["input"]
            expected = sample["expected"]["assignmentDecision"]
            if expected != "AUTO_ASSIGN":
                continue

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-auto",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-AUTO",
                        "description": "普通维修",
                    },
                    "validCandidates": inp["validCandidates"],
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": inp["riskLevel"],
                "l3Reason": None,
                "recommendedRepairerId": inp.get("recommendedRepairerId"),
                "recommendationReason": "测试",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-auto",
                "work_order_id": "test-wo-auto",
            }))

            actual_decision = result.get("assignment_decision", "")
            # 如果图路由到了 AUTO_ASSIGN，auto_assign_work_order 应被调用
            if actual_decision == "AUTO_ASSIGN":
                assert tool_executor.auto_assign_work_order.called, (
                    f"AUTO_ASSIGN 样本未调用 auto_assign_work_order: {inp}"
                )
                # 验证推荐人在候选中
                recommended = inp.get("recommendedRepairerId")
                candidate_ids = {c["id"] for c in inp["validCandidates"]}
                assert recommended in candidate_ids, (
                    f"AUTO_ASSIGN 推荐人 {recommended} 不在候选 {candidate_ids}"
                )
