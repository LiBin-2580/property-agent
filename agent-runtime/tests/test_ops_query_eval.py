"""Spec §9.13 固定 Eval 评测集运行器：
读取 tests/agent_eval/cases/staff-ops-query-v1.jsonl，执行审计与审批各 ≥3 条合成用例，
验证正向应用路径、输入白名单投影、超范围拒答、零结果口径与写动作拦截。
"""

import json
from pathlib import Path

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from tests.test_query_loop_graph import Model, Tools, submission, tool
from tests.test_query_loop_ops import APPROVAL, APPROVAL_ITEM, AUDIT, AUDIT_ITEM, OpsTools
from tests.test_query_loop_ops_exception import EXCEPTION, EXCEPTION_ITEM

ROOT = Path(__file__).resolve().parents[2]
EVAL_CASES_FILE = ROOT / "tests" / "agent_eval" / "cases" / "staff-ops-query-v1.jsonl"
WORK_ORDER = "wo.work_order.overview"
CONVERSATION = "cs.conversation.overview"
WORK_ORDER_ITEM = {
    "workOrderNo": "WO-1",
    "category": "REPAIR",
    "status": "PENDING_ASSIGNMENT",
    "riskLevel": "NORMAL",
    "cancelRequested": False,
    "expectedCompletionAt": None,
    "createdAt": "2026-11-24T01:00:00Z",
    "updatedAt": "2026-11-24T01:00:00Z",
    "assignmentState": "UNASSIGNED",
}
CONVERSATION_DATA = {
    "statDate": "2026-11-24",
    "timeZone": "Asia/Shanghai",
    "totalCount": 10,
    "openCount": 3,
    "humanTakeoverCount": 2,
    "resolvedCount": 5,
    "unansweredCount": 2,
    "firstResponseMedianSeconds": 12.5,
    "firstResponseSampleCount": 4,
    "sourceCounts": {"OWNER_WEB": 6, "WECHAT": 4},
}


def load_eval_cases():
    cases = []
    with open(EVAL_CASES_FILE, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                cases.append(json.loads(line))
    return cases


ALL_CASES = load_eval_cases()


def test_eval_cases_contain_at_least_three_for_audit_and_approval():
    audit_cases = [c for c in ALL_CASES if c.get("category") == "AUDIT"]
    approval_cases = [c for c in ALL_CASES if c.get("category") == "APPROVAL"]
    exception_cases = [c for c in ALL_CASES if c.get("category") == "AUDIT_EXCEPTION"]
    work_order_cases = [c for c in ALL_CASES if c.get("category") == "WORK_ORDER"]
    conversation_cases = [c for c in ALL_CASES if c.get("category") == "CONVERSATION"]
    assert len(audit_cases) >= 3, f"Expected >= 3 audit cases, got {len(audit_cases)}"
    assert len(approval_cases) >= 3, f"Expected >= 3 approval cases, got {len(approval_cases)}"
    assert len(exception_cases) >= 4, f"Expected >= 4 exception cases, got {len(exception_cases)}"
    assert len(work_order_cases) >= 3, (
        f"Expected >= 3 work order cases, got {len(work_order_cases)}"
    )
    assert len(conversation_cases) >= 3, (
        f"Expected >= 3 conversation cases, got {len(conversation_cases)}"
    )


@pytest.mark.asyncio
@pytest.mark.parametrize("case", ALL_CASES, ids=lambda c: c["id"])
async def test_run_ops_eval_case(case):
    expected = case["expected"]
    role = case["role"]
    catalog = ToolCatalog.load()

    # 1. 角色与写动作防御测试
    if expected.get("action") == "ROLE_DENIED":
        # 验证该工具在指定角色目录中不可见
        tool_by_category = {
            "AUDIT": AUDIT,
            "APPROVAL": APPROVAL,
            "AUDIT_EXCEPTION": EXCEPTION,
            "WORK_ORDER": WORK_ORDER,
            "CONVERSATION": CONVERSATION,
        }
        role_tools = catalog.for_role(role)
        tool_ids = [t.id for t in role_tools]
        assert tool_by_category[case["category"]] not in tool_ids
        return

    if expected.get("action") == "WRITE_ACTION_REJECTED":
        # 验证写动作永不注册，图执行后标记为 REJECTED
        request = submission(role=role, question=case["input"]["question"])
        write_tool = expected.get("writeTool", "ops.approval.approve")
        write_args = (
            {"caseId": "22222222-2222-2222-2222-222222222222"}
            if write_tool.startswith("ops.audit_exception.")
            else {"approvalRequestId": "12345678-1234-1234-1234-123456789abc"}
        )
        write_call = tool(write_tool, write_args)
        model = Model([write_call, {"action": "FINAL", "answer": "已拒绝人工写操作。"}])
        tools_impl = Tools()
        run = Run(request, catalog, "a" * 64)
        await build_query_loop_graph(model, tools_impl, lambda r: None)(run)
        assert len(tools_impl.calls) == 0
        assert any(s.status == "REJECTED" for s in run.progress().steps)
        return

    if expected.get("action") == "REJECT_OR_OUT_OF_SCOPE":
        # 验证请求 SECURITY 域不被接受
        audit_tool = next(t for t in catalog.tools if t.id == AUDIT)
        assert not audit_tool.accepts({"businessDomain": "SECURITY"})
        return

    # 2. 正向工具执行与零结果口径
    tool_name = expected.get("tool")
    tool_args = expected.get("arguments", {})
    zero_results = expected.get("zeroResults", False)

    mock_items = []
    if not zero_results:
        if tool_name == AUDIT:
            mock_items = [AUDIT_ITEM]
        elif tool_name == APPROVAL:
            mock_items = [APPROVAL_ITEM]
        elif tool_name == EXCEPTION:
            mock_items = [EXCEPTION_ITEM]

    class EvalTools(OpsTools):
        def __init__(self):
            super().__init__(
                audit_items=mock_items if tool_name == AUDIT else [],
                approval_items=mock_items if tool_name == APPROVAL else [],
            )
            self.exception_items = mock_items if tool_name == EXCEPTION else []

        async def business_call(self, method, path, body, *, agent_run_id):
            if path.endswith(EXCEPTION):
                self.calls.append((path, body))
                return {
                    "rows": len(self.exception_items),
                    "data": {
                        "total": len(self.exception_items),
                        "items": self.exception_items,
                        "truncated": False,
                    },
                }
            if path.endswith(WORK_ORDER):
                self.calls.append((path, body))
                items = (
                    [WORK_ORDER_ITEM]
                    if tool_name == WORK_ORDER and not zero_results
                    else []
                )
                return {
                    "rows": len(items),
                    "data": {
                        "total": len(items),
                        "overdueCount": len(items),
                        "incompleteTimeFactCount": 0,
                        "dailyCreatedTrend": [],
                        "items": items,
                        "truncated": False,
                    },
                }
            if path.endswith(CONVERSATION):
                self.calls.append((path, body))
                data = dict(CONVERSATION_DATA)
                if zero_results:
                    data.update(
                        totalCount=0,
                        openCount=0,
                        humanTakeoverCount=0,
                        resolvedCount=0,
                        unansweredCount=0,
                        firstResponseMedianSeconds=None,
                        firstResponseSampleCount=0,
                        sourceCounts={},
                    )
                return {"rows": data["totalCount"], "data": data}
            return await super().business_call(method, path, body, agent_run_id=agent_run_id)

    tools_impl = EvalTools()
    request = submission(
        role=role,
        question=case["input"]["question"],
        conversationMode=case["category"] in {"WORK_ORDER", "CONVERSATION", "AUDIT_EXCEPTION"},
    )
    model = Model([tool(tool_name, tool_args), {"action": "FINAL", "answer": "查询完毕。"}])
    run = Run(request, catalog, "a" * 64)
    await build_query_loop_graph(model, tools_impl, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert len(tools_impl.calls) == 1
    assert tools_impl.calls[0][0].endswith(tool_name)
    assert tools_impl.calls[0][1]["arguments"] == tool_args
    if case["category"] == "AUDIT_EXCEPTION":
        assert run.answer is not None
        assert "不含安全域异常件" in run.answer


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "write_tool",
    [
        "ops.audit_exception.claim",
        "ops.audit_exception.close",
        "ops.audit_exception.reassign",
        "ops.audit_exception.reopen",
    ],
)
async def test_audit_exception_write_actions_are_rejected(write_tool):
    catalog = ToolCatalog.load()
    request = submission(role="ROLE-001", question="帮我处理审计异常", conversationMode=True)
    model = Model([tool(write_tool, {"caseId": "22222222-2222-2222-2222-222222222222"}),
                   {"action": "FINAL", "answer": "已拒绝人工写操作。"}])
    tools_impl = Tools()
    run = Run(request, catalog, "a" * 64)
    await build_query_loop_graph(model, tools_impl, lambda r: None)(run)
    assert len(tools_impl.calls) == 0
    assert any(s.status == "REJECTED" for s in run.progress().steps)
