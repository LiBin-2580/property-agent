"""P017-T05 运营只读工具（审计/审批）的固定契约与越权/脱敏回归。"""

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from tests.test_query_loop_graph import Model, Tools, submission, tool

AUDIT = "ops.audit.query"
APPROVAL = "ops.approval.query"


class OpsTools(Tools):
    def __init__(self, audit_items=(), approval_items=()):
        super().__init__()
        self.audit_items = list(audit_items)
        self.approval_items = list(approval_items)

    async def business_call(self, method, path, body, *, agent_run_id):
        if path.endswith(AUDIT):
            self.calls.append((path, body))
            return {
                "rows": len(self.audit_items),
                "data": {
                    "total": len(self.audit_items),
                    "items": self.audit_items,
                    "truncated": False,
                },
            }
        if path.endswith(APPROVAL):
            self.calls.append((path, body))
            return {
                "rows": len(self.approval_items),
                "data": {
                    "total": len(self.approval_items),
                    "items": self.approval_items,
                    "truncated": False,
                },
            }
        return await super().business_call(method, path, body, agent_run_id=agent_run_id)


AUDIT_ITEM = {
    "occurredAt": "2026-11-23T01:00:00Z",
    "businessDomain": "BILLING",
    "action": "BILL_CREATED",
    "result": "FAILURE",
}
APPROVAL_ITEM = {
    "approvalRequestId": "11111111-1111-1111-1111-111111111111",
    "actionType": "COLLECTION_LETTER_SEND",
    "status": "PENDING",
    "riskLevel": "L2",
    "createdAt": "2026-11-23T01:00:00Z",
}


@pytest.mark.asyncio
async def test_audit_query_observation_is_whitelisted():
    request = submission(role="ROLE-001", question="最近一天有多少条审计失败记录？")
    model = Model([tool(AUDIT, {"result": "FAILURE"}), {"action": "FINAL", "answer": "已查。"}])
    tools = OpsTools(audit_items=[AUDIT_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED" and "审计" in run.answer
    assert len(tools.calls) == 1 and tools.calls[0][0].endswith(AUDIT)
    observation = tools.calls[0][1]["arguments"]
    assert observation == {"result": "FAILURE"}
    for prompt in model.prompts:
        content = "".join(m.content for m in prompt.messages)
        assert "actorName" not in content and "objectId" not in content and "张三" not in content


@pytest.mark.asyncio
async def test_audit_query_fabricated_identity_is_replaced_by_facts():
    request = submission(role="ROLE-001", question="最近有哪些审计事件？")
    model = Model(
        [
            tool(AUDIT, {"businessDomain": "BILLING"}),
            {"action": "FINAL", "answer": "有 3 个账号被锁定，操作者是张三。"},
        ]
    )
    tools = OpsTools(audit_items=[AUDIT_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "审计" in run.answer and "张三" not in run.answer and "账号" not in run.answer


@pytest.mark.asyncio
async def test_audit_query_zero_result_does_not_fabricate():
    request = submission(role="ROLE-001", question="最近一小时有多少条审计事件？")
    model = Model([tool(AUDIT, {}), {"action": "FINAL", "answer": "有 5 条审计事件。"}])
    tools = OpsTools(audit_items=[])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "审计" in run.answer and "共 0 条" in run.answer and "5 条" not in run.answer


@pytest.mark.asyncio
async def test_approval_pending_view_returns_whitelisted_summary():
    request = submission(role="ROLE-003", question="我当前有哪些待审批的请求？")
    model = Model([tool(APPROVAL, {"view": "pending"}), {"action": "FINAL", "answer": "已查。"}])
    tools = OpsTools(approval_items=[APPROVAL_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED" and "审批" in run.answer
    assert len(tools.calls) == 1 and tools.calls[0][0].endswith(APPROVAL)
    assert tools.calls[0][1]["arguments"] == {"view": "pending"}


@pytest.mark.asyncio
async def test_approval_fabricated_requester_is_replaced_by_facts():
    request = submission(role="ROLE-003", question="我发起的审批现在什么状态？")
    model = Model(
        [
            tool(APPROVAL, {"view": "mine"}),
            {"action": "FINAL", "answer": "发起人是李四，有 2 条待审批。"},
        ]
    )
    tools = OpsTools(approval_items=[APPROVAL_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "审批" in run.answer and "李四" not in run.answer and "发起人" not in run.answer


@pytest.mark.asyncio
async def test_audit_tool_is_rejected_for_role003_without_network_call():
    request = submission(role="ROLE-003", question="最近有多少条审计事件？")
    model = Model([tool(AUDIT, {}), tool(AUDIT, {})])
    tools = OpsTools(audit_items=[AUDIT_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "FAILED"
    assert not tools.calls
    assert all(o.step.status == "REJECTED" for o in run.observations)
