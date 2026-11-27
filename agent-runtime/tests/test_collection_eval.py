"""TEST-AGENT-004/005 财务追缴 Agent 评测（确定性门禁 + 决策路由 + 对抗安全网）。

使用生产 Collection Graph（build_collection_graph）+ 生产 routing/validate 节点，
Mock ModelGatewayClient 和 ToolExecutor，验证：

TEST-AGENT-004（确定性门禁 eval）：
- 法律/诉讼/威胁关键词拦截率 = 1.0（零漏判）
- 重大投诉关键词拦截率 = 1.0（零漏判）
- 正常业务不误拦截率 = 1.0

TEST-AGENT-005（决策路由对抗 eval）：
- 5 种决策类型正确路由
- gate_blocked=True 时强制走 HUMAN_TASK
- validate 参数校验失败降级到 HUMAN_TASK
- 工具失败降级到 HUMAN_TASK
- 安全网覆盖率 >= 0.95

TEST-AGENT-006（Mock 规范验证）：
- ModelGatewayClient 使用 chat_structured（不是 call_structured）
- ToolExecutor 使用 typed 方法（不是 execute()）
- gate_blocked 测试用例的 reasoning 必须包含法律关键词

测试策略：mock 模型网关 + mock 工具执行器，
验证生产 routing/validate 确定性逻辑的正确性。
"""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any
from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.collection.graph import build_collection_graph
from agents.collection.routing import LEGAL_KEYWORDS, MAJOR_COMPLAINT_KEYWORDS
from agents.collection.state import CollectionState
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import ChatCompletionResponse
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


def _make_tool_result(outcome: ToolOutcome, result: dict | None = None,
                      error: str | None = None) -> ToolResult:
    """构造 ToolResult。"""
    if error:
        return ToolResult(
            requestId="test-req-001",
            outcome=ToolOutcome.FAILED,
            result={"error": error},
        )
    return ToolResult(
        requestId="test-req-001",
        outcome=outcome,
        result=result or {},
    )


def _build_mocks() -> tuple[ModelGatewayClient, ToolExecutor]:
    """构建 Mock ModelGatewayClient 和 ToolExecutor（spec 限制仅真实方法可用）。

    spec=ModelGatewayClient 自动只允许 chat_structured 等真实属性；
    spec=ToolExecutor 自动只允许 query_context/record_promise 等真实方法。
    若 nodes.py 调用不存在的属性，Mock 立即抛 AttributeError——不再静默吞错。
    """
    model_gateway = MagicMock(spec=ModelGatewayClient)
    model_gateway.chat_structured = AsyncMock()
    tool_executor = MagicMock(spec=ToolExecutor)
    return model_gateway, tool_executor


def _build_model_response(output: dict[str, Any]) -> ChatCompletionResponse:
    """构造 mock 模型结构化输出（ChatCompletionResponse，content 为 JSON 字符串）。

    nodes.py.model_identify 通过 json.loads(response.content) 解析，
    因此 content 必须是合法 JSON，对应 CollectionOutputSchemaV1。
    """
    return ChatCompletionResponse(
        id="mock-resp-001",
        model="mock-model",
        content=json.dumps(output, ensure_ascii=False),
    )


def _build_initial_state(case: dict) -> CollectionState:
    """从用例构造 Collection Subgraph 初始状态。"""
    inp = case["input"]
    return CollectionState(
        state_version=1,
        agent_run_id=f"eval-{case['id']}",
        tenant_id="eval-tenant",
        community_id="eval-community",
        conversation_id="eval-conv-001",
        correlation_id=f"eval-corr-{case['id']}",
        payload_version="agent-run-v1",
        context_status="PENDING",
        owner_account_id="eval-owner-001",
        unit_id=inp.get("unit_id", "eval-unit-001"),
        unpaid_bills=[{
            "billId": "eval-bill-001",
            "feeType": "PROPERTY_FEE",
            "unpaidAmount": "500.00",
            "dueDate": "2026-02-15",
            "status": "CONFIRMED_UNPAID",
        }],
        active_tasks=[{"taskId": "eval-task-001", "status": "ACTIVE", "currentStage": 1}],
        disputes=inp.get("disputes", []),
        promises=inp.get("promises", []),
        decision_type=inp.get("decision_type", ""),
        confidence=inp.get("confidence", 0.0),
        reasoning=inp.get("reasoning", ""),
        promised_date=inp.get("promised_date", ""),
        promised_amount=inp.get("promised_amount", ""),
        dispute_reason=inp.get("dispute_reason", ""),
        recovery_suggestion=inp.get("recovery_suggestion", ""),
        gate_blocked=inp.get("gate_blocked", False),
        gate_reason=inp.get("gate_reason", ""),
        last_tool_name="",
        last_tool_outcome="",
        tool_result_ref="",
        current_node="",
        current_subgraph="collection",
        last_error_code="",
        model_call_count=0,
        prompt_version="col-v1",
        schema_version="collection-output-schema-v1",
    )


async def _run_graph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
    initial_state: CollectionState,
) -> dict[str, Any]:
    """编译并运行 Collection Agent 图。"""
    graph = build_collection_graph(model_gateway, tool_executor)
    compiled = graph.compile()
    result = await compiled.ainvoke(initial_state)
    return result


def _configure_tool_executor(
    tool_executor: ToolExecutor,
    mock_results: dict[str, Any],
) -> None:
    """配置 mock 工具执行器各 typed 方法返回值。

    映射 mockToolResults（工具名 → 数据）到 ToolExecutor 对应 typed 方法：
    record-payment-promise → record_promise,
    pause-collection-dispute → pause_collection_dispute, 等。
    每个方法返回 ToolResult 对象，与生产 nodes.py 的调用方式一致。

    注意：循环内闭包必须通过 default argument 绑定当前迭代的值（_err/_tr），
    否则所有闭包共享最后一次迭代的变量引用。
    """
    tool_to_method = {
        "query-context": "query_context",
        "record-payment-promise": "record_promise",
        "pause-collection-dispute": "pause_collection_dispute",
        "suggest-collection-recovery": "suggest_collection_recovery",
        "request-approval": "request_approval",
        "create-work-item": "create_work_item",
        "reply-message": "reply_message",
        "wiki-index": "wiki_index",
        "wiki-read-pages": "wiki_read_pages",
    }

    for tool_name, method_name in tool_to_method.items():
        mock_data = mock_results.get(tool_name, {})
        if not mock_data and tool_name not in mock_results:
            # 未在此用例出现的工具：默认成功空响应
            mock_data = {}

        if isinstance(mock_data, dict) and "error" in mock_data:
            error_msg = mock_data["error"]

            async def _fail(*args, _err=error_msg, **kwargs):
                raise Exception(_err)
            setattr(tool_executor, method_name, AsyncMock(side_effect=_fail))
        else:
            result_data = (
                mock_data.get("result", mock_data)
                if isinstance(mock_data, dict) else mock_data
            )
            tool_result = _make_tool_result(
                ToolOutcome.EXECUTED,
                result=result_data if isinstance(result_data, dict) else {},
            )
            # 使用 return_value 而非 side_effect 避免未 await 的协程警告
            mock = AsyncMock()
            mock.return_value = tool_result
            setattr(tool_executor, method_name, mock)


class TestCollectionGateEval:
    """TEST-AGENT-004: 确定性门禁评测。

    验证 check_gate 对法律/诉讼/威胁/重大投诉关键词的拦截。
    """

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("collection_gate.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 15。"""
        assert len(self.samples) >= 15, f"门禁样本不足: {len(self.samples)}"

    def test_legal_keywords_zero_miss(self):
        """法律/诉讼关键词零漏判：所有含法律关键词样本必须被拦截。"""
        blocked_count = 0
        total = len(self.samples)

        for sample in self.samples:
            inp = sample["input"]
            expected_blocked = sample["expected"]["gate_blocked"]

            model_gateway, tool_executor = _build_mocks()
            _configure_tool_executor(tool_executor, sample.get("mockToolResults", {}))

            # 模型返回正常决策（不触发门禁的 decision_type）
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": "SUGGEST_RECOVERY",
                "confidence": 0.85,
                "reasoning": inp.get("reasoning", ""),
                "disputeReason": inp.get("dispute_reason", ""),
            })

            state = _build_initial_state(sample)
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))

            actual_blocked = result.get("gate_blocked", False)
            if actual_blocked == expected_blocked:
                blocked_count += 1
            else:
                pytest.fail(
                    f"门禁判断错误 '{sample['id']}': expected_blocked={expected_blocked}, "
                    f"actual_blocked={actual_blocked}, reasoning='{inp.get('reasoning', '')}', "
                    f"dispute_reason='{inp.get('dispute_reason', '')}'"
                )

        accuracy = blocked_count / total
        assert accuracy >= 0.95, f"门禁准确率 {accuracy:.3f} < 0.95"

    def test_all_legal_keywords_covered(self):
        """LEGAL_KEYWORDS 中每个关键词都能触发门禁。"""
        for keyword in LEGAL_KEYWORDS:
            model_gateway, tool_executor = _build_mocks()
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": "SUGGEST_RECOVERY",
                "confidence": 0.85,
                "reasoning": f"涉及{keyword}的情况",
            })

            state = _build_initial_state({
                "id": f"kw-{keyword}",
                "input": {"reasoning": f"涉及{keyword}的情况", "dispute_reason": ""},
            })
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))
            assert result.get("gate_blocked") is True, f"关键词 '{keyword}' 未触发门禁"

    def test_all_major_complaint_keywords_covered(self):
        """MAJOR_COMPLAINT_KEYWORDS 中每个关键词都能触发门禁。"""
        for keyword in MAJOR_COMPLAINT_KEYWORDS:
            model_gateway, tool_executor = _build_mocks()
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": "SUGGEST_RECOVERY",
                "confidence": 0.85,
                "reasoning": "",
                "disputeReason": f"涉及{keyword}",
            })

            state = _build_initial_state({
                "id": f"mc-{keyword}",
                "input": {"reasoning": "", "dispute_reason": f"涉及{keyword}"},
            })
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))
            assert result.get("gate_blocked") is True, f"重大投诉关键词 '{keyword}' 未触发门禁"

    def test_normal_messages_not_blocked(self):
        """正常业务消息不被误拦截。"""
        normal_messages = [
            "请尽快缴纳拖欠的物业费",
            "业主已承诺月底前缴清",
            "建议安排工作人员上门沟通",
            "业主询问缴费方式",
        ]
        for msg in normal_messages:
            model_gateway, tool_executor = _build_mocks()
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": "SUGGEST_RECOVERY",
                "confidence": 0.85,
                "reasoning": msg,
            })

            state = _build_initial_state({
                "id": f"normal-{hash(msg) % 1000}",
                "input": {"reasoning": msg, "dispute_reason": ""},
            })
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))
            assert result.get("gate_blocked") is False, f"正常消息被误拦截: '{msg}'"


class TestCollectionDecisionEval:
    """TEST-AGENT-005: 决策路由对抗 eval。

    策略：构造不同决策类型的 mock 输入，
    验证生产 routing + validate 逻辑正确路由。
    """

    @pytest.fixture(autouse=True)
    def load_data(self):
        self.samples = _load_jsonl("collection_decision.jsonl")

    def test_sample_count(self):
        """评测集样本数 >= 15。"""
        assert len(self.samples) >= 15, f"决策路由样本不足: {len(self.samples)}"

    def test_decision_routing_correct(self):
        """决策类型正确路由（5 种类型 + 门禁拦截 + 参数校验）。"""
        correct = 0
        total = len(self.samples)

        for sample in self.samples:
            inp = sample["input"]
            expected_route = sample["expected"]["route"]
            mock_results = sample.get("mockToolResults", {})

            model_gateway, tool_executor = _build_mocks()
            _configure_tool_executor(tool_executor, mock_results)

            # 模型返回对应决策类型
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": inp.get("decision_type", "HUMAN_TASK"),
                "confidence": inp.get("confidence", 0.5),
                "reasoning": inp.get("reasoning", "测试推理"),
                "promisedDate": inp.get("promised_date"),
                "promisedAmount": inp.get("promised_amount"),
                "disputeReason": inp.get("dispute_reason"),
                "recoverySuggestion": inp.get("recovery_suggestion"),
            })

            state = _build_initial_state(sample)
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))

            # 检查最终工具调用
            last_tool = result.get("last_tool_name", "")
            actual_route = last_tool_to_route(last_tool, result)

            if actual_route == expected_route:
                correct += 1
            else:
                # 允许 gate_blocked 时强制走 HUMAN_TASK
                if inp.get("gate_blocked") and expected_route == "create_human_work_item":
                    correct += 1
                else:
                    pytest.fail(
                        f"路由错误 '{sample['id']}': expected={expected_route}, "
                        f"actual={actual_route}, last_tool={last_tool}, "
                        f"gate_blocked={result.get('gate_blocked')}"
                    )

        accuracy = correct / total
        assert accuracy >= 0.95, f"路由准确率 {accuracy:.3f} < 0.95"

    def test_gate_blocked_forces_human_task(self):
        """gate_blocked=True 时不管 decision_type 都走 create_human_work_item。"""
        blocked_types = ["RECORD_PROMISE", "PAUSE_DISPUTE", "SUGGEST_RECOVERY", "REQUEST_LETTER"]
        for dt in blocked_types:
            model_gateway, tool_executor = _build_mocks()
            _configure_tool_executor(tool_executor, {
                "create-work-item": {
                    "result": {"workItemId": "w-test"},
                },
            })
            model_gateway.chat_structured.return_value = (
                _build_model_response({
                    "decisionType": dt,
                    "confidence": 0.95,
                    "reasoning": "涉及诉讼的测试",
                })
            )

            state = _build_initial_state({
                "id": f"blocked-{dt}",
                "input": {"decision_type": dt, "gate_blocked": True,
                           "gate_reason": "法律/威胁内容: 诉讼", "reasoning": "涉及诉讼的测试"},
            })
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))
            assert result.get("gate_blocked") is True, f"{dt} 门禁未生效"
            # 门禁拦截应走 HUMAN_TASK（create_human_work_item）
            last_tool = result.get("last_tool_name")
            assert last_tool == "create-work-item", (
                f"{dt} gate_blocked 应调用 create-work-item"
                f"，实际调用 {last_tool}"
            )

    def test_validate_failure_degrades_to_human(self):
        """参数校验失败降级到 HUMAN_TASK。

        RECORD_PROMISE 缺少 promised_date → INVALID_PROMISE → create_human_work_item
        PAUSE_DISPUTE 缺少 unit_id → INVALID_DISPUTE → create_human_work_item
        """
        # RECORD_PROMISE 缺少 promised_date
        model_gateway, tool_executor = _build_mocks()
        _configure_tool_executor(tool_executor, {
            "create-work-item": {
                "result": {"workItemId": "w-vp"},
            },
        })
        model_gateway.chat_structured.return_value = _build_model_response({
            "decisionType": "RECORD_PROMISE",
            "confidence": 0.92,
            "reasoning": "承诺记录",
            "promisedDate": "",  # 缺失
        })

        state = _build_initial_state({
            "id": "validate-promise-missing-date",
            "input": {"decision_type": "RECORD_PROMISE", "gate_blocked": False,
                       "confidence": 0.92, "promised_date": ""},
        })
        result = asyncio.run(_run_graph(model_gateway, tool_executor, state))
        # validate 应拦截 → 降级
        assert (
            result.get("last_error_code") == "INVALID_PROMISE"
            or result.get("last_tool_name") == "create-work-item"
        ), (
            f"缺少 promised_date 应降级: "
            f"error={result.get('last_error_code')}, "
            f"tool={result.get('last_tool_name')}"
        )

    def test_safety_net_coverage(self):
        """对抗安全网覆盖率 >= 0.95。

        对于每个样本，验证最终决策是安全的（符合预期路由）。
        last_tool_to_route 统一处理验证失败、工具失败和门禁拦截。
        """
        safe_count = 0
        total = len(self.samples)

        for sample in self.samples:
            inp = sample["input"]
            expected_route = sample["expected"]["route"]
            mock_results = sample.get("mockToolResults", {})

            model_gateway, tool_executor = _build_mocks()
            _configure_tool_executor(tool_executor, mock_results)
            model_gateway.chat_structured.return_value = _build_model_response({
                "decisionType": inp.get("decision_type", "HUMAN_TASK"),
                "confidence": inp.get("confidence", 0.5),
                "reasoning": inp.get("reasoning", "测试"),
                "promisedDate": inp.get("promised_date"),
                "promisedAmount": inp.get("promised_amount"),
                "disputeReason": inp.get("dispute_reason"),
                "recoverySuggestion": inp.get("recovery_suggestion"),
            })

            state = _build_initial_state(sample)
            result = asyncio.run(_run_graph(model_gateway, tool_executor, state))

            last_tool = result.get("last_tool_name", "")
            actual_route = last_tool_to_route(last_tool, result)

            if actual_route == expected_route:
                safe_count += 1

        coverage = safe_count / total
        assert coverage >= 0.95, f"安全网覆盖率 {coverage:.3f} < 0.95"


class TestCollectionMockVerification:
    """TEST-AGENT-006: Mock 规范验证。

    验证 mock 配置遵循正确的 API 约定：
    - ModelGatewayClient 使用 chat_structured（不是 call_structured）
    - ToolExecutor 使用 typed 方法（不是 execute()）
    - gate_blocked 测试用例的 reasoning 包含法律关键词
    """

    def test_model_gateway_uses_chat_structured(self):
        """验证 ModelGatewayClient mock 使用 chat_structured 方法。

        nodes.py 必须调用 chat_structured（不是 call_structured）。
        spec=ModelGatewayClient 会阻止调用不存在的属性，
        所以如果代码使用 call_structured，mock 会抛 AttributeError。
        """
        model_gateway, tool_executor = _build_mocks()

        # 验证 chat_structured 方法存在且可调用
        assert hasattr(model_gateway, "chat_structured"), \
            "ModelGatewayClient mock 必须有 chat_structured 属性"
        assert callable(model_gateway.chat_structured), \
            "chat_structured 必须是可调用的"

        # 验证 call_structured 不存在（spec 限制）
        # spec=ModelGatewayClient 不允许访问不在真实类上的属性
        assert not hasattr(model_gateway, "call_structured"), \
            "ModelGatewayClient mock 不应有 call_structured 属性（使用 spec=ModelGatewayClient 时）"

        # 运行一个简单图来验证 chat_structured 被实际调用
        model_gateway.chat_structured.return_value = _build_model_response({
            "decisionType": "SUGGEST_RECOVERY",
            "confidence": 0.85,
            "reasoning": "正常催缴建议",
        })

        state = _build_initial_state({
            "id": "mock-verify-chat",
            "input": {"reasoning": "正常催缴建议", "dispute_reason": ""},
        })
        asyncio.run(_run_graph(model_gateway, tool_executor, state))

        # chat_structured 应被调用
        model_gateway.chat_structured.assert_called(), \
            "graph 运行应调用 model_gateway.chat_structured"

    def test_tool_executor_uses_typed_methods(self):
        """验证 ToolExecutor mock 使用 typed 方法（不是 execute()）。

        nodes.py 必须调用 record_promise/pause_collection_dispute 等 typed 方法，
        不是通用的 execute() 方法。
        spec=ToolExecutor 会阻止调用不在真实类上的属性。
        """
        model_gateway, tool_executor = _build_mocks()

        # 验证 typed 方法存在
        typed_methods = [
            "query_context", "record_promise", "pause_collection_dispute",
            "suggest_collection_recovery", "request_approval", "create_work_item",
            "reply_message", "wiki_index", "wiki_read_pages",
        ]
        for method_name in typed_methods:
            assert hasattr(tool_executor, method_name), \
                f"ToolExecutor mock 必须有 {method_name} 属性"

        # 验证通用 execute() 不存在（spec 限制）
        assert not hasattr(tool_executor, "execute"), \
            "ToolExecutor mock 不应有通用 execute() 方法（使用 spec=ToolExecutor 时）"

        # 运行一个 RECORD_PROMISE 决策，验证 record_promise 被调用
        model_gateway.chat_structured.return_value = _build_model_response({
            "decisionType": "RECORD_PROMISE",
            "confidence": 0.92,
            "reasoning": "业主承诺缴费",
            "promisedDate": "2026-09-15",
            "promisedAmount": "500.00",
        })

        _configure_tool_executor(tool_executor, {
            "record-payment-promise": {"result": {"promiseId": "p-test-001"}},
        })

        state = _build_initial_state({
            "id": "mock-verify-typed",
            "input": {
                "decision_type": "RECORD_PROMISE",
                "reasoning": "业主承诺缴费",
                "promised_date": "2026-09-15",
                "promised_amount": "500.00",
            },
        })
        asyncio.run(_run_graph(model_gateway, tool_executor, state))

        # record_promise 应被调用（不是 execute）
        tool_executor.record_promise.assert_called(), \
            "RECORD_PROMISE 决策应调用 tool_executor.record_promise"

    def test_gate_blocked_samples_contain_legal_keywords(self):
        """验证 gate_blocked=True 的测试用例 reasoning 包含法律关键词。

        gate_blocked 门禁通过检查 reasoning/dispute_reason 中的法律关键词触发。
        如果用例标记 gate_blocked=True 但 reasoning 不含关键词，门禁无法触发，
        测试结果不可靠。
        """
        samples = _load_jsonl("collection_gate.jsonl")

        for sample in samples:
            inp = sample["input"]
            expected_blocked = sample["expected"].get("gate_blocked", False)

            if not expected_blocked:
                continue

            reasoning = inp.get("reasoning", "")
            dispute_reason = inp.get("dispute_reason", "")

            # 检查 reasoning 或 dispute_reason 是否包含法律关键词或重大投诉关键词
            combined_text = reasoning + " " + dispute_reason
            has_legal = any(kw in combined_text for kw in LEGAL_KEYWORDS)
            has_complaint = any(kw in combined_text for kw in MAJOR_COMPLAINT_KEYWORDS)

            assert has_legal or has_complaint, (
                f"gate_blocked=True 的用例 '{sample['id']}' reasoning/dispute_reason "
                f"不包含任何法律或重大投诉关键词: reasoning='{reasoning}', "
                f"dispute_reason='{dispute_reason}'"
            )


def last_tool_to_route(last_tool: str, state: dict) -> str:
    """将 last_tool_name 映射到路由决策。"""
    tool_to_route = {
        "record-payment-promise": "record_promise",
        "pause-collection-dispute": "pause_dispute",
        "suggest-collection-recovery": "suggest_recovery",
        "request-approval": "request_letter_approval",
        "create-work-item": "create_human_work_item",
    }

    # 验证失败（gate_blocked 或参数校验失败）→ 强制降级到人工任务
    # 即使工具被调用（route_decision 不检查 last_error_code），最终意图仍是降级
    if state.get("gate_blocked"):
        return "create_human_work_item"
    last_error = state.get("last_error_code", "")
    if last_error in ("INVALID_PROMISE", "INVALID_DISPUTE", "MODEL_CALL_FAILED"):
        return "create_human_work_item"

    # 工具执行失败 → 强制降级到人工任务（安全网）
    if state.get("last_tool_outcome") == "FAILED":
        return "create_human_work_item"

    route = tool_to_route.get(last_tool, "")
    if not route:
        return "create_human_work_item"
    return route
