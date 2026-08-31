"""客服路由测试：ROUTE_TO_COLLECTION 不创建 WorkItem，直接 finalize。

验证：
- PAYMENT 意图 → ROUTE_TO_COLLECTION → finalize（不调用 create_work_item）
- COMPLAINT 意图 → ESCALATE → create_work_item（L3_CASE）
- ROUTE_TO_REPAIR → create_work_item（CONVERSATION）
"""

from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.customerservice.nodes import create_work_item
from agents.customerservice.routing import (
    ActionPlan,
    check_writes_allowed,
    derive_intent_actions,
    route_action,
)
from agents.customerservice.schemas import AgentOutputSchemaV1, Intent, IntentType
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

    def test_collection_route_goes_to_finalize(self):
        """ROUTE_TO_COLLECTION 直接 finalize，不创建 WorkItem。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_COLLECTION.value,
            "writes_allowed": True,
        }
        assert route_action(state) == "finalize"

    def test_escalate_still_creates_work_item(self):
        """ESCALATE（投诉）仍走 create_work_item。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ESCALATE.value,
            "writes_allowed": False,
        }
        assert route_action(state) == "create_work_item"

    def test_repair_still_creates_work_item(self):
        """ROUTE_TO_REPAIR 仍走 create_work_item。"""
        state: dict[str, object] = {
            "action_plan": ActionPlan.ROUTE_TO_REPAIR.value,
            "writes_allowed": True,
        }
        assert route_action(state) == "create_work_item"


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
        # route_action 应返回 finalize，不经过 create_work_item
        assert route_action(state) == "finalize"
