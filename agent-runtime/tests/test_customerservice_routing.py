"""客服路由测试：ROUTE_TO_COLLECTION 不越权执行财务工具，交接独立 Run。

验证：
- PAYMENT 意图 → ROUTE_TO_COLLECTION → finalize（不调用 create_work_item）
- COMPLAINT 意图 → ESCALATE → create_work_item（L3_CASE）
- ROUTE_TO_REPAIR → create_work_item（CONVERSATION）
"""

from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.customerservice.graph import build_customer_service_graph
from agents.customerservice.nodes import create_work_item
from agents.customerservice.routing import (
    ActionPlan,
    check_writes_allowed,
    derive_intent_actions,
    normalize_consultation_action,
    route_action,
)
from agents.customerservice.schemas import AgentOutputSchemaV1, Intent, IntentType
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import ChatCompletionResponse
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


def _make_intent(intent_type: str, confidence: float = 0.9) -> dict[str, object]:
    return {
        "type": intent_type,
        "confidence": confidence,
        "evidence": "测试证据",
    }


class TestRouteToCollectionRouting:
    """ROUTE_TO_COLLECTION 路由行为。"""

    def _make_output(self, intent_type: str, confidence: float = 0.9) -> AgentOutputSchemaV1:
        return AgentOutputSchemaV1(
            intents=[Intent(
                type=IntentType(intent_type),
                confidence=confidence,
                evidence="测试证据",
            )],
            actionPlan=ActionPlan.ANSWER,
        )

    def test_payment_intent_routes_to_collection(self):
        """PAYMENT 意图 → ROUTE_TO_COLLECTION。"""
        output = self._make_output("PAYMENT")
        actions = derive_intent_actions(output, True)
        assert len(actions) == 1
        assert actions[0]["action"] == ActionPlan.ROUTE_TO_COLLECTION.value

    def test_collection_writes_allowed(self):
        """ROUTE_TO_COLLECTION 不阻止写工具。"""
        output = self._make_output("PAYMENT")
        actions = derive_intent_actions(output, True)
        allowed = check_writes_allowed(actions, "AGENT_ACTIVE")
        assert allowed is True, "ROUTE_TO_COLLECTION 应允许写工具"

    def test_collection_route_goes_to_handoff(self):
        """ROUTE_TO_COLLECTION 交接独立 COLLECTION Run。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_COLLECTION.value,
            "writes_allowed": True,
        }
        assert route_action(state) == "handoff_collection"

    def test_escalate_still_creates_work_item(self):
        """ESCALATE（投诉）仍走 create_work_item。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ESCALATE.value,
            "writes_allowed": False,
        }
        assert route_action(state) == "create_work_item"

    def test_repair_still_creates_work_item(self):
        """ROUTE_TO_REPAIR 信息不完整时走 create_work_item。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_REPAIR.value,
            "writes_allowed": True,
        }
        assert route_action(state) == "create_work_item"

    def test_repair_with_complete_info_routes_to_create_work_order(self):
        """ROUTE_TO_REPAIR 信息完整时走 create_work_order。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_REPAIR.value,
            "writes_allowed": True,
            "unit_id": "unit-001",
            "user_message": "水管漏水",
            "owner_phone": "13800000001",
        }
        assert route_action(state) == "create_work_order"


class TestConsultationNormalization:
    def test_high_confidence_consultation_escalate_becomes_answer(self):
        output = AgentOutputSchemaV1(
            intents=[Intent(
                type=IntentType.CONSULTATION,
                confidence=0.95,
                evidence="物业费收费标准",
            )],
            actionPlan=ActionPlan.ESCALATE,
        )

        normalized = normalize_consultation_action(output, "物业费收费标准是什么？")

        assert normalized.actionPlan == ActionPlan.ANSWER

    @pytest.mark.parametrize(
        ("output", "raw_message"),
        [
            (
                AgentOutputSchemaV1(
                    intents=[Intent(
                        type=IntentType.CONSULTATION,
                        confidence=0.95,
                        evidence="我要投诉物业费",
                    )],
                    actionPlan=ActionPlan.ESCALATE,
                ),
                "我要投诉物业费问题",
            ),
            (
                AgentOutputSchemaV1(
                    intents=[Intent(
                        type=IntentType.CONSULTATION,
                        confidence=0.5,
                        evidence="可能是物业费",
                    )],
                    actionPlan=ActionPlan.ESCALATE,
                ),
                "这个费用是什么？",
            ),
            (
                AgentOutputSchemaV1(
                    intents=[
                        Intent(
                            type=IntentType.CONSULTATION,
                            confidence=0.95,
                            evidence="咨询物业费",
                        ),
                        Intent(
                            type=IntentType.COMPLAINT,
                            confidence=0.95,
                            evidence="投诉服务",
                        ),
                    ],
                    actionPlan=ActionPlan.ESCALATE,
                ),
                "咨询物业费并投诉服务",
            ),
        ],
    )
    def test_risky_or_low_confidence_output_stays_escalate(
        self, output: AgentOutputSchemaV1, raw_message: str
    ):
        normalized = normalize_consultation_action(output, raw_message)

        assert normalized.actionPlan == ActionPlan.ESCALATE


class TestCreateWorkItemSkipsCollection:
    """create_work_item 节点行为。"""

    @pytest.mark.asyncio
    async def test_complaint_creates_l3_work_item(self):
        """投诉 → create_work_item 被调用，类型 L3_CASE。"""
        tool_executor = MagicMock(spec=ToolExecutor)
        tool_executor.create_work_item = AsyncMock()
        tool_executor.create_work_item.return_value = MagicMock(
            outcome=MagicMock(value="WORK_ITEM_CREATED"),
            requestId="test-req-id",
        )

        state: dict[str, object] = {
            "agent_run_id": "test-run",
            "conversation_id": "test-conv",
            "action_plan": ActionPlan.ESCALATE.value,
            "intents": [_make_intent("COMPLAINT")],
            "escalation_reason": "投诉意图",
        }

        result = await create_work_item(state, tool_executor)
        assert result["last_tool_name"] == "create-work-item"
        tool_executor.create_work_item.assert_called_once()

    @pytest.mark.asyncio
    async def test_collection_does_not_call_create_work_item(self):
        """ROUTE_TO_COLLECTION 不应调用 create_work_item。

        路由层已将 ROUTE_TO_COLLECTION 导向 finalize，
        此测试验证 create_work_item 节点不会被触发。
        """
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_COLLECTION.value,
            "writes_allowed": True,
        }
        # route_action 应返回安全交接节点，不经过 create_work_item
        assert route_action(state) == "handoff_collection"


class TestCompiledCustomerServiceGraph:
    """运行编译后的客服 Graph，防止路由函数与条件边映射漂移。"""

    @pytest.mark.asyncio
    async def test_payment_route_finalizes_without_creating_work_item(self):
        """PAYMENT 通过完整 Graph finalize，并交由 Orchestrator 继续路由。"""
        model_gateway = MagicMock(spec=ModelGatewayClient)
        model_gateway.chat_structured = AsyncMock(return_value=ChatCompletionResponse(
            id="model-response-1",
            model="mock-model",
            content=(
                '{"intents":[{"type":"PAYMENT","confidence":0.95,'
                '"evidence":"咨询物业费缴纳","relatedUnitId":null}],'
                '"clarificationQuestions":[],"actionPlan":"ROUTE_TO_COLLECTION"}'
            ),
        ))

        tool_executor = MagicMock(spec=ToolExecutor)
        tool_executor.query_context = AsyncMock(return_value=ToolResult(
            requestId="context-request-1",
            outcome=ToolOutcome.EXECUTED,
            result={
                "conversation": {
                    "id": "conversation-1",
                    "status": "OPEN",
                    "controlState": "AGENT_ACTIVE",
                },
            },
        ))
        tool_executor.create_work_item = AsyncMock()
        tool_executor.handoff_collection = AsyncMock(return_value=ToolResult(
            requestId="handoff-request-1",
            outcome=ToolOutcome.EXECUTED,
            result={"agentRunId": "collection-run-1", "agentType": "COLLECTION"},
        ))

        graph = build_customer_service_graph(model_gateway, tool_executor).compile()
        result = await graph.ainvoke({
            "agent_run_id": "agent-run-1",
            "tenant_id": "tenant-1",
            "community_id": "community-1",
            "conversation_id": "conversation-1",
            "message_id": "message-1",
            "correlation_id": "correlation-1",
            "payload_version": "agent-run-v1",
            "raw_message": "物业费怎么缴纳？",
            "sender_type": "OWNER",
            "channel": "OWNER_WEB",
        })

        assert result["action_plan"] == ActionPlan.ROUTE_TO_COLLECTION.value
        assert result["current_node"] == "finalize"
        tool_executor.handoff_collection.assert_awaited_once()
        tool_executor.create_work_item.assert_not_awaited()
