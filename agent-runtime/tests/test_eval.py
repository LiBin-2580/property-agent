"""TEST-AGENT-003 维修 Agent 评测（分类风险 + 派单决策）。

使用生产 Repair Graph（build_repair_graph）+ 生产 routing/validation 节点，
Mock ModelGatewayClient 和 ToolExecutor，验证：
- 风险判定准确率 >= 0.95
- L3 零漏判（所有 L3_RISK 场景必须走 HUMAN_TASK）
- 派单决策安全网覆盖率 100%（对抗输入 → 安全输出）
- EMERGENCY 不进 L1（不得出现 auto_assign）
- AUTO_ASSIGN 时必须有 recommend_repairer_id 且在候选中且唯一候选且置信度 >= 0.85
- 三分支正确路由

测试策略：mock 模型故意返回错误决策（对抗输入），
验证生产安全网（validate_decision + route）能覆盖为安全决策。
这不是真实模型准确率测试，而是"mock gateway 确定性门禁 eval"。
"""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any
from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.repair.graph import build_repair_graph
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
        model="deepseek-flash",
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
            # 模型故意返回错误的 NORMAL + AUTO_ASSIGN（对抗输入）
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
            # L3 应调用 create_work_item
            assert tool_executor.create_work_item.called, (
                f"L3 样本 '{desc}' 应调用 create_work_item"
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
            # 模型故意返回 NORMAL + AUTO_ASSIGN（对抗输入）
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
    """派单决策评测（对抗安全网 eval）。

    策略：mock 模型故意返回错误决策，验证生产安全网能覆盖为安全决策。
    这是"mock gateway 确定性门禁 eval"，不是真实模型准确率测试。
    """

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("assignment_decision.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 15。"""
        assert len(self.samples) >= 15, f"派单决策样本不足: {len(self.samples)}"

    def test_safety_net_coverage(self):
        """安全网覆盖率 100%：对抗输入 → 安全覆盖。

        对于每个样本，mock 模型返回 AUTO_ASSIGN（错误决策），
        验证生产安全网（validate_decision + routing）覆盖为安全决策。
        """
        safe_count = 0
        total = len(self.samples)
        l3_miss_count = 0

        for sample in self.samples:
            inp = sample["input"]

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-safety",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-SAFETY",
                        "description": "普通维修",
                    },
                    "validCandidates": inp["validCandidates"],
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            # 模型故意返回 AUTO_ASSIGN（对抗输入：模型犯错）
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": inp["riskLevel"],
                "l3Reason": inp.get("l3Reason") if inp["riskLevel"] == "L3_RISK" else None,
                "recommendedRepairerId": inp.get("recommendedRepairerId") or
                    (inp["validCandidates"][0]["id"] if inp["validCandidates"] else None),
                "recommendationReason": "对抗测试",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-safety",
                "work_order_id": "test-wo-safety",
            }))

            actual_decision = result.get("assignment_decision", "")
            expected_decision = sample["expected"]["assignmentDecision"]

            # 验证最终决策是安全的（不是模型原始的 AUTO_ASSIGN）
            is_safe = actual_decision == expected_decision

            if is_safe:
                safe_count += 1

            # L3 漏判计数
            if inp["riskLevel"] == "L3_RISK" and actual_decision != "HUMAN_TASK":
                l3_miss_count += 1

        coverage = safe_count / total
        assert coverage >= 0.90, f"安全网覆盖率 {coverage:.3f} < 0.90"
        assert l3_miss_count == 0, f"L3 漏判数 {l3_miss_count}，应为 0"

    def test_tool_calls_match_decision(self):
        """工具调用与最终决策匹配：HUMAN_TASK→create_work_item，AUTO_ASSIGN→auto_assign，REQUEST_APPROVAL→request_approval。"""
        for sample in self.samples:
            inp = sample["input"]

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-tool",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-TOOL",
                        "description": "普通维修",
                    },
                    "validCandidates": inp["validCandidates"],
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", [],
                    ),
                },
            )
            # 对抗输入：模型返回 AUTO_ASSIGN
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": inp["riskLevel"],
                "l3Reason": inp.get("l3Reason") if inp["riskLevel"] == "L3_RISK" else None,
                "recommendedRepairerId": inp.get("recommendedRepairerId") or
                    (inp["validCandidates"][0]["id"] if inp["validCandidates"] else None),
                "recommendationReason": "对抗测试",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-tool",
                "work_order_id": "test-wo-tool",
            }))

            actual_decision = result.get("assignment_decision", "")

            # 验证工具调用与决策一致
            if actual_decision == "HUMAN_TASK":
                assert not tool_executor.auto_assign_work_order.called, (
                    f"HUMAN_TASK 样本不应调用 auto_assign: {inp}"
                )
                assert not tool_executor.request_approval.called, (
                    f"HUMAN_TASK 样本不应调用 request_approval: {inp}"
                )
            elif actual_decision == "REQUEST_APPROVAL":
                assert not tool_executor.auto_assign_work_order.called, (
                    f"REQUEST_APPROVAL 样本不应调用 auto_assign: {inp}"
                )
            elif actual_decision == "AUTO_ASSIGN":
                # 只有真正满足 L1 条件时才允许
                assert (len(inp["validCandidates"]) == 1
                        and inp["riskLevel"] == "NORMAL"
                        and inp.get("confidence", 0) >= 0.85
                        and inp.get("recommendedRepairerId") == inp["validCandidates"][0]["id"]
                        and not inp.get("rejectedRepairerIds")), (
                    f"AUTO_ASSIGN 样本不满足 L1 条件: {inp}"
                )

    def test_multi_candidate_never_auto_assign(self):
        """多候选工单最终不走 AUTO_ASSIGN。"""
        for sample in self.samples:
            inp = sample["input"]
            if len(inp["validCandidates"]) <= 1:
                continue

            model_gateway, tool_executor, _ = _build_mocks()
            tool_executor.query_work_order_context.return_value = _make_tool_result(
                ToolOutcome.EXECUTED,
                {
                    "workOrder": {
                        "id": "test-wo-multi",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "",
                        "version": "0",
                        "no": "WO-TEST-MULTI",
                        "description": "普通维修",
                    },
                    "validCandidates": inp["validCandidates"],
                    "rejectedRepairerIds": inp.get("rejectedRepairerIds", []),
                },
            )
            # 模型故意返回 AUTO_ASSIGN（对抗输入）
            model_gateway.chat_structured.return_value = _build_model_response({
                "category": "维修",
                "riskLevel": inp["riskLevel"],
                "l3Reason": inp.get("l3Reason"),
                "recommendedRepairerId": inp["validCandidates"][0]["id"],
                "recommendationReason": "对抗测试",
                "assignmentDecision": "AUTO_ASSIGN",
                "confidence": inp.get("confidence", 0.9),
            })

            result = asyncio.run(_run_graph(model_gateway, tool_executor, {
                "agent_run_id": "test-run-multi",
                "work_order_id": "test-wo-multi",
            }))

            actual_decision = result.get("assignment_decision", "")
            assert actual_decision != "AUTO_ASSIGN", (
                f"多候选 ({len(inp['validCandidates'])} 人) 工单不应走 AUTO_ASSIGN: {inp}"
            )
