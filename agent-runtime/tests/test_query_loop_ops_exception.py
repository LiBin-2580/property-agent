"""P017-T06 审计异常处置只读工具与 B4 兜底的固定契约回归。"""

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from tests.test_query_loop_graph import Model, Tools, submission, tool

EXCEPTION = "ops.audit_exception.query"

EXCEPTION_ITEM = {
    "caseId": "22222222-2222-2222-2222-222222222222",
    "status": "CLOSED",
    "assigneeState": "MINE",
    "sourceOccurredAt": "2026-11-24T01:00:00Z",
    "sourceBusinessDomain": "BILLING",
    "sourceAction": "BILL_CREATED",
    "sourceResult": "FAILURE",
    "resolution": "FIXED",
    "createdAt": "2026-11-24T01:05:00Z",
    "updatedAt": "2026-11-24T02:00:00Z",
}


class ExceptionTools(Tools):
    def __init__(self, items=()):
        super().__init__()
        self.items = list(items)

    async def business_call(self, method, path, body, *, agent_run_id):
        if path.endswith(EXCEPTION):
            self.calls.append((path, body))
            return {
                "rows": len(self.items),
                "data": {
                    "total": len(self.items),
                    "items": self.items,
                    "truncated": False,
                },
            }
        return await super().business_call(method, path, body, agent_run_id=agent_run_id)


@pytest.mark.asyncio
async def test_audit_exception_observation_is_whitelisted():
    request = submission(role="ROLE-001", question="有哪些未认领的异常处置？")
    model = Model(
        [
            tool(EXCEPTION, {"assignment": "unassigned"}),
            {"action": "FINAL", "answer": "已查。"},
        ]
    )
    tools = ExceptionTools(items=[EXCEPTION_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED" and "审计异常处置" in run.answer
    assert len(tools.calls) == 1 and tools.calls[0][0].endswith(EXCEPTION)
    assert tools.calls[0][1]["arguments"] == {"assignment": "unassigned"}
    for prompt in model.prompts:
        content = "".join(m.content for m in prompt.messages)
        assert "assigneeActorId" not in content
        assert "createdByActorId" not in content
        assert '"reason"' not in content
        assert "张三" not in content


@pytest.mark.asyncio
async def test_audit_exception_zero_result_does_not_fabricate():
    request = submission(role="ROLE-001", question="当前有哪些未处理的审计异常？")
    model = Model([tool(EXCEPTION, {}), {"action": "FINAL", "answer": "有 7 条待处置。"}])
    tools = ExceptionTools(items=[])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "共 0 条" in run.answer and "7 条" not in run.answer


@pytest.mark.asyncio
async def test_audit_exception_is_rejected_for_role003_without_network_call():
    request = submission(role="ROLE-003", question="有哪些未处理的审计异常？")
    model = Model([tool(EXCEPTION, {}), tool(EXCEPTION, {})])
    tools = ExceptionTools(items=[EXCEPTION_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "FAILED"
    assert not tools.calls
    assert all(o.step.status == "REJECTED" for o in run.observations)


@pytest.mark.asyncio
async def test_audit_exception_rejects_out_of_enum_arguments():
    request = submission(role="ROLE-001", question="查未认领的异常处置")
    model = Model(
        [tool(EXCEPTION, {"assignment": "other"}), tool(EXCEPTION, {"assignment": "other"})]
    )
    tools = ExceptionTools(items=[EXCEPTION_ITEM])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "FAILED"
    assert not tools.calls
    assert all(o.step.status == "REJECTED" for o in run.observations)


@pytest.mark.asyncio
async def test_follow_up_out_of_scope_final_falls_back_to_guidance():
    """B4：含追问词的非业务问题不再报 INVALID_MODEL_OUTPUT。"""
    request = submission(role="ROLE-001", question="再看看天气", clarifyEnabled=True)
    model = Model(
        [
            {"action": "FINAL", "answer": "我只能查询物业相关数据。"},
            {"action": "FINAL", "answer": "我只能查询物业相关数据。"},
        ]
    )
    tools = ExceptionTools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert run.answer and "可查询" in run.answer and "审计异常处置" in run.answer
    assert not tools.calls
