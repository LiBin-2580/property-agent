"""P017-T09/T10 财务明细、运营看板与制度检索的固定契约回归。"""

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.demo import missing_unpaid_period
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from tests.test_query_loop_graph import Model, Tools, submission, tool

BILLS = "fin.bills.query"
ARREARS = "fin.arrears.query"
STANDARD = "fin.charge_standard.query"
DASHBOARD = "ops.dashboard.overview"
KNOWLEDGE = "kb.article.search"

BILLS_DATA = {
    "filters": {"feeType": "PROPERTY_FEE", "periodStart": "2026-11-01", "periodEnd": "2026-11-30"},
    "total": 1,
    "items": [
        {
            "billNo": "B001",
            "feeType": "PROPERTY_FEE",
            "periodStart": "2026-11-01",
            "periodEnd": "2026-11-30",
            "amount": "300.00",
            "paidAmount": "0.00",
            "unpaidAmount": "300.00",
            "dueDate": "2026-11-30",
            "status": "CONFIRMED_UNPAID",
        }
    ],
    "truncated": False,
}
ARREARS_DATA = {
    "filters": {"feeType": None},
    "asOfDate": "2026-11-25",
    "total": 1,
    "stageCounts": {"days1To6": 0, "days7To14": 0, "days15To29": 0, "days30Plus": 1},
    "items": [
        {
            "billNo": "B001",
            "feeType": "PROPERTY_FEE",
            "dueDate": "2026-03-01",
            "unpaidAmount": "300.00",
            "arrearsDays": 50,
        }
    ],
    "truncated": False,
}
STANDARD_DATA = {
    "filters": {"feeType": None, "status": "ACTIVE", "includeHistory": True},
    "total": 1,
    "items": [
        {
            "standardName": "物业费",
            "feeType": "PROPERTY_FEE",
            "unitPrice": "2.50",
            "billingPeriod": "MONTH",
            "status": "ACTIVE",
            "effectiveFrom": "2026-01-01",
            "effectiveTo": None,
        }
    ],
    "history": [
        {
            "standardName": "物业费",
            "feeType": "PROPERTY_FEE",
            "oldUnitPrice": "2.00",
            "newUnitPrice": "2.50",
            "effectiveFrom": "2026-01-01",
            "createdAt": "2026-01-01T00:00:00Z",
        }
    ],
    "historyTruncated": False,
    "truncated": False,
}
DASHBOARD_DATA = {
    "asOf": "2026-11-25T01:00:00Z",
    "health": "ATTENTION",
    "metrics": {
        "pendingWorkItems": 3,
        "overdueWorkOrders": None,
        "pendingApprovals": 2,
        "activeDisputes": 0,
        "arrearsBillCount": None,
        "arrearsAmount": None,
    },
    "activityAvailable": False,
    "activity": [],
}
KNOWLEDGE_DATA = {
    "keyword": "装修押金",
    "total": 1,
    "items": [
        {
            "articleId": "11111111-1111-1111-1111-111111111111",
            "title": "装修押金规定",
            "snippet": "装修前需缴纳押金。",
            "category": "装修",
        }
    ],
}


class P3P4Tools(Tools):
    def __init__(self, data_by_tool=None):
        super().__init__()
        self.data_by_tool = data_by_tool or {}

    async def business_call(self, method, path, body, *, agent_run_id):
        for tool_id, data in self.data_by_tool.items():
            if path.endswith(tool_id):
                self.calls.append((path, body))
                rows = data.get("total", len(data.get("items", [])))
                return {"rows": rows, "data": data}
        return await super().business_call(method, path, body, agent_run_id=agent_run_id)


def test_arrears_overview_keeps_period_requirement_for_unpaid_bills():
    assert missing_unpaid_period(
        submission(role="ROLE-003", question="3 天以上未缴物业费")
    )
    assert not missing_unpaid_period(
        submission(role="ROLE-003", question="当前欠费 30 天以上的有多少")
    )
    assert not missing_unpaid_period(
        submission(role="ROLE-003", question="查欠费明细")
    )
    assert not missing_unpaid_period(
        submission(role="ROLE-003", question="欠费账单 30 天以上有多少")
    )


def test_catalog_exposes_new_tools_with_boolean_arguments():
    catalog = ToolCatalog.load()
    role001 = [t.id for t in catalog.for_role("ROLE-001")]
    role002 = [t.id for t in catalog.for_role("ROLE-002")]
    role003 = [t.id for t in catalog.for_role("ROLE-003")]
    for tool_id in (BILLS, ARREARS, STANDARD, DASHBOARD, KNOWLEDGE):
        assert tool_id in role001
    for tool_id in (BILLS, ARREARS, STANDARD, KNOWLEDGE):
        assert tool_id in role003
    assert KNOWLEDGE in role002
    assert DASHBOARD not in role002 and DASHBOARD not in role003

    dashboard = next(t for t in catalog.tools if t.id == DASHBOARD)
    assert dashboard.accepts({"includeActivity": True})
    assert not dashboard.accepts({"includeActivity": "true"})
    knowledge = next(t for t in catalog.tools if t.id == KNOWLEDGE)
    assert knowledge.accepts({"keyword": "装修押金", "limit": 5})
    assert knowledge.accepts({"keyword": "装修押金", "limit": 5, "pageType": "POLICY"})
    assert not knowledge.accepts({"keyword": "装修押金", "pageType": "INVALID"})
    assert not knowledge.accepts({"keyword": "", "limit": 5})
    assert not knowledge.accepts({"keyword": "   ", "limit": 5})
    assert not knowledge.accepts({"keyword": "装修押金", "limit": 11})
    bills = next(t for t in catalog.tools if t.id == BILLS)
    assert not bills.accepts({"unitId": "11111111-1111-1111-1111-111111111111"})


@pytest.mark.asyncio
async def test_bills_and_arrears_facts_are_whitelisted():
    request = submission(
        role="ROLE-003", question="查 2026 年 11 月账单明细", conversationMode=True
    )
    tools = P3P4Tools({BILLS: BILLS_DATA})
    model = Model(
        [tool(BILLS, {"feeType": "PROPERTY_FEE"}), {"action": "FINAL", "answer": "已查。"}]
    )
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED" and "账单明细" in run.answer
    assert "B001" in run.answer and "300.00" in run.answer
    for prompt in model.prompts:
        content = "".join(m.content for m in prompt.messages)
        assert "ownerName" not in content and "unitName" not in content

    request = submission(role="ROLE-003", question="欠费阶段分布怎么样", conversationMode=True)
    tools = P3P4Tools({ARREARS: ARREARS_DATA})
    model = Model([tool(ARREARS, {}), {"action": "FINAL", "answer": "已查。"}])
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)
    assert run.status == "SUCCEEDED" and "30 天以上 1 张" in run.answer
    assert "dueDate" not in run.answer


@pytest.mark.asyncio
async def test_charge_standard_history_is_included():
    request = submission(role="ROLE-003", question="现在的收费标准调整过吗", conversationMode=True)
    data = dict(STANDARD_DATA)
    data["historyTruncated"] = True
    tools = P3P4Tools({STANDARD: data})
    model = Model(
        [tool(STANDARD, {"includeHistory": True}), {"action": "FINAL", "answer": "已查。"}]
    )
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "2.00" in run.answer and "2.50" in run.answer
    assert "仅展示前 10 个标准" in run.answer
    assert "approvalId" not in run.answer and "decidedBy" not in run.answer


@pytest.mark.asyncio
async def test_dashboard_unavailable_metrics_are_not_zero_filled():
    request = submission(role="ROLE-001", question="今天运营有什么要关注的", conversationMode=True)
    tools = P3P4Tools({DASHBOARD: DASHBOARD_DATA})
    model = Model(
        [tool(DASHBOARD, {"includeActivity": True}), {"action": "FINAL", "answer": "已查。"}]
    )
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "暂不可用" in run.answer
    assert "pausedAgents" not in run.answer and "unavailableMetrics" not in run.answer


@pytest.mark.asyncio
async def test_knowledge_search_returns_published_snippets_only():
    request = submission(role="ROLE-001", question="制度里装修押金怎么规定", conversationMode=True)
    tools = P3P4Tools({KNOWLEDGE: KNOWLEDGE_DATA})
    model = Model(
        [tool(KNOWLEDGE, {"keyword": "装修押金"}), {"action": "FINAL", "answer": "已查。"}]
    )
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert "装修押金规定" in run.answer and "装修前需缴纳押金" in run.answer
    assert "publishedBy" not in run.answer


@pytest.mark.asyncio
async def test_knowledge_long_snippet_survives_canonical_facts():
    data = dict(KNOWLEDGE_DATA)
    snippet = "押金" * 95
    data["items"] = [
        {
            "articleId": "11111111-1111-1111-1111-111111111111",
            "title": "装修押金规定" * 12,
            "snippet": snippet,
            "category": "装修",
        }
    ]
    request = submission(role="ROLE-001", question="制度里装修押金怎么规定", conversationMode=True)
    tools = P3P4Tools({KNOWLEDGE: data})
    model = Model(
        [tool(KNOWLEDGE, {"keyword": "装修押金"}), {"action": "FINAL", "answer": "已查。"}]
    )
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert snippet[:20] in run.answer


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("role", "tool_id", "question"),
    [
        ("ROLE-003", DASHBOARD, "今天运营看板怎么样"),
        ("ROLE-002", DASHBOARD, "今天运营看板怎么样"),
        ("ROLE-002", BILLS, "查账单明细"),
    ],
)
async def test_new_tools_are_denied_for_unpermitted_roles(role, tool_id, question):
    request = submission(role=role, question=question, conversationMode=True)
    model = Model([tool(tool_id, {}), tool(tool_id, {})])
    tools = P3P4Tools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "FAILED" and not tools.calls
    assert all(o.step.status == "REJECTED" for o in run.observations)


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "write_tool",
    [
        "fin.bills.cancel",
        "fin.bills.register_payment",
        "fin.charge_standard.disable",
        "ops.dashboard.export",
        "kb.article.publish",
    ],
)
async def test_new_domain_write_actions_are_rejected_without_network_calls(write_tool):
    request = submission(role="ROLE-001", question="帮我处理这些账单", conversationMode=True)
    model = Model([tool(write_tool, {}), {"action": "FINAL", "answer": "已拒绝人工写操作。"}])
    tools = P3P4Tools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert not tools.calls
    assert any(s.status == "REJECTED" for s in run.progress().steps)
