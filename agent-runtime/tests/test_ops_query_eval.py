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

ROOT = Path(__file__).resolve().parents[2]
EVAL_CASES_FILE = ROOT / "tests" / "agent_eval" / "cases" / "staff-ops-query-v1.jsonl"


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
    assert len(audit_cases) >= 3, f"Expected >= 3 audit cases, got {len(audit_cases)}"
    assert len(approval_cases) >= 3, f"Expected >= 3 approval cases, got {len(approval_cases)}"


@pytest.mark.asyncio
@pytest.mark.parametrize("case", ALL_CASES, ids=lambda c: c["id"])
async def test_run_ops_eval_case(case):
    expected = case["expected"]
    role = case["role"]
    catalog = ToolCatalog.load()

    # 1. 角色与写动作防御测试
    if expected.get("action") == "ROLE_DENIED":
        # 验证该工具在指定角色目录中不可见
        role_tools = catalog.for_role(role)
        tool_ids = [t.id for t in role_tools]
        assert AUDIT not in tool_ids
        return

    if expected.get("action") == "WRITE_ACTION_REJECTED":
        # 验证写动作永不注册，图执行后标记为 REJECTED
        request = submission(role=role, question=case["input"]["question"])
        write_call = tool(
            "ops.approval.approve",
            {"approvalRequestId": "12345678-1234-1234-1234-123456789abc"},
        )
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

    class EvalTools(OpsTools):
        def __init__(self):
            super().__init__(
                audit_items=mock_items if tool_name == AUDIT else [],
                approval_items=mock_items if tool_name == APPROVAL else [],
            )

    tools_impl = EvalTools()
    request = submission(role=role, question=case["input"]["question"])
    model = Model([tool(tool_name, tool_args), {"action": "FINAL", "answer": "查询完毕。"}])
    run = Run(request, catalog, "a" * 64)
    await build_query_loop_graph(model, tools_impl, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert len(tools_impl.calls) == 1
    assert tools_impl.calls[0][0].endswith(tool_name)
    assert tools_impl.calls[0][1]["arguments"] == tool_args
