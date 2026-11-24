"""Actual LangGraph turns with deterministic model decisions and the deployed tool catalog."""

import json
from uuid import uuid4

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import TurnInput
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from model_gateway.contracts import Completion, CompletionUsage
from model_gateway.staff_templates import ApprovedCompletion


def submission(**changes):
    fields = {
        "turnId": str(uuid4()),
        "tenantId": str(uuid4()),
        "communityId": str(uuid4()),
        "actorId": str(uuid4()),
        "role": "ROLE-003",
        "question": "查三月账单，如有再查催缴",
        "modelId": "deepseek-flash",
        "modelConfigRevision": 2,
        "deploymentFingerprint": "a" * 64,
        "catalogVersion": "staff-query-tools-v2",
        "catalogDigest": ToolCatalog.load().fingerprint,
        "asOfDate": "2026-04-20",
    }
    return TurnInput.model_validate(fields | changes)


def tool(id, args=None):
    return {"action": "TOOL", "tool_id": id, "arguments": args or {}}


class Model:
    def __init__(self, replies):
        self.replies = iter(replies)
        self.prompts = []

    async def complete(self, permission: ApprovedCompletion, *, agent_run_id: str):
        request = permission.request()
        self.prompts.append(request)
        raw = next(self.replies)
        return Completion(
            model_id=request.binding.model_id,
            text=json.dumps(raw, ensure_ascii=False) if not isinstance(raw, str) else raw,
            tool_calls=(),
            finish_reason="stop",
            usage=CompletionUsage(),
        )


class Tools:
    def __init__(self):
        self.calls = []

    async def call(self, method, path, body, *, agent_run_id):
        if path == "/internal/agent-tools/staff-query-permission":
            return {"allowed": True}
        return await self.business_call(method, path, body, agent_run_id=agent_run_id)

    async def business_call(self, method, path, body, *, agent_run_id):
        self.calls.append((path, body))
        if path.endswith("fin.collection.tasks"):
            return {
                "rows": 1,
                "data": {"total": 1, "items": [{"billNo": "M01", "status": "ACTIVE", "stage": 1}]},
            }
        return {
            "rows": 1,
            "data": {
                "items": [{"billNo": "M01", "unpaidAmount": "100.00"}],
                "people": 1,
                "bills": 1,
                "amount": "100.00",
                "total": 1,
                "unpaidResult": {
                    "people": 1,
                    "bills": 1,
                    "amount": "100.00",
                    "unassignedBills": 0,
                    "unassignedAmount": "0.00",
                    "billNos": ["M01"],
                    "readAt": "2026-04-20T02:03:04Z",
                },
            },
        }


@pytest.mark.asyncio
async def test_two_decisions_depend_on_the_observation():
    first = "fin.bills.unpaid_query"
    next_tool = "fin.collection.tasks"
    model = Model(
        [
            tool(first, {"period": "2026-03"}),
            tool(next_tool, {"billNos": ["M01"]}),
            {"action": "FINAL", "answer": "查到 M01。"},
        ]
    )
    tools = Tools()
    run = Run(submission(), ToolCatalog.load(), "a" * 64)
    graph = build_query_loop_graph(model, tools, lambda r: None)
    await graph(run)
    assert run.status == "SUCCEEDED" and all(
        v in run.answer for v in ("M01", "100.00", "进行中", "催缴任务")
    )
    assert len(tools.calls) == 2 and run.model_calls == 3
    assert [o.step.status for o in run.observations] == ["OK", "OK"]
    assert "M01" not in model.prompts[0].messages[-1].content
    assert "M01" in model.prompts[1].messages[-1].content
    assert str(run.request.actorId) not in "".join(m.content for m in model.prompts[1].messages)


async def exercise(replies, tools=None, *, request=None, initialize=None, guard=None):
    model = Model(replies)
    tools = tools if tools is not None else Tools()
    run = Run(request or submission(), ToolCatalog.load(), "a" * 64)
    if initialize:
        initialize(run)
    await build_query_loop_graph(model, tools, guard or (lambda r: None))(run)
    return run, model, tools


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "bad",
    [
        '{"action":"FINAL","answer":"ok","extra":true}',
        '{"action":"FINAL","action":"TOOL","answer":"x"}',
        '{"action":"FINAL"}',
        '{"action":"FINAL","answer":" "}',
        '{"action":"TOOL","tool_id":"fin.collection.tasks","arguments":[]} trailing',
        '{"action":"TOOL","tool_id":"fin.collection.tasks","arguments":{"x":NaN}}',
    ],
)
async def test_invalid_model_decision_retries_once_without_business_call(bad):
    run, model, tools = await exercise([bad, bad])
    assert (run.status, run.failure_code, run.model_calls) == ("FAILED", "INVALID_MODEL_OUTPUT", 2)
    assert not tools.calls and len(model.prompts) == 2


@pytest.mark.asyncio
async def test_no_business_facts_without_an_actual_read():
    fake = {"action": "FINAL", "answer": "张三欠费 80000 元。"}
    run, _, tools = await exercise([fake, fake])
    assert run.status == "FAILED" and "80000" not in run.answer and not tools.calls
    run, _, _ = await exercise([{"action": "FINAL", "answer": "张三未缴清，姓名李四。"}])
    assert "张三" not in run.answer and "李四" not in run.answer
    run, _, _ = await exercise([{"action": "FINAL", "answer": "请问具体哪个月份？"}])
    assert run.status == "SUCCEEDED" and "月份" in run.answer


@pytest.mark.asyncio
async def test_unsupported_number_after_real_read_cannot_be_published():
    invented = {"action": "FINAL", "answer": "M01 尚欠 123456 元。"}
    run, _, _ = await exercise(
        [tool("fin.bills.unpaid_query", {"period": "2026-03"}), invented, invented]
    )
    assert run.status == "SUCCEEDED" and "123456" not in run.answer
    assert "100.00" in run.answer and "未查询" in run.answer
    assert run.unpaid.amount == "100.00"


@pytest.mark.asyncio
async def test_unknown_and_out_of_schema_tools_are_rejected_without_network_io():
    run, _, tools = await exercise(
        [tool("fin.payment.write"), tool("fin.collection.tasks", {"tenantId": "other"})]
    )
    assert run.failure_code == "TOOL_FAILURES" and len(tools.calls) == 0
    assert [(s.toolId, s.status) for s in run.progress().steps] == [
        ("unregistered", "REJECTED"),
        ("fin.collection.tasks", "REJECTED"),
    ]


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "bad",
    [
        {"billNos": []},
        {"billNos": ["X"] * 2},
        {"billNos": [str(i) for i in range(21)]},
        {"billNos": [1]},
        {"status": "UNKNOWN"},
        {"communityId": "different"},
    ],
)
async def test_catalog_limits_and_types_are_exact(bad):
    run, _, tools = await exercise(
        [tool("fin.collection.tasks", bad), tool("fin.collection.tasks", bad)]
    )
    assert run.status == "FAILED" and not tools.calls


@pytest.mark.asyncio
async def test_repeated_failed_tool_is_not_called_twice_and_partial_failure_is_honest():
    from tool_client.errors import ToolClientError, ToolErrorCode

    class Intermittent(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            if path.endswith("collection.tasks"):
                self.calls.append((path, body))
                raise ToolClientError(
                    ToolErrorCode.SERVICE_UNAVAILABLE, "private failure", status_code=503
                )
            return await super().business_call(method, path, body, agent_run_id=agent_run_id)

    task = tool("fin.collection.tasks", {"billNos": ["M01"]})
    run, _, tools = await exercise([tool("fin.bills.unpaid_query"), task, task], Intermittent())
    assert len(tools.calls) == 2 and [s.status for s in run.progress().steps] == [
        "OK",
        "TOOL_ERROR",
        "REJECTED",
    ]
    assert run.failure_code == "TOOL_FAILURES" and "已识别责任人 1 人" in run.answer
    assert "private failure" not in run.progress().model_dump_json()
    run, _, _ = await exercise(
        [tool("fin.bills.unpaid_query"), task, {"action": "FINAL", "answer": "没有催缴记录"}],
        Intermittent(),
    )
    assert run.status == "FAILED" and "没有催缴记录" not in run.answer


@pytest.mark.asyncio
async def test_real_empty_result_stops_after_one_tool_in_same_graph():
    class Empty(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            self.calls.append((path, body))
            return {
                "rows": 0,
                "data": {
                    "total": 0,
                    "items": [],
                    "unpaidResult": {
                        "people": 0,
                        "bills": 0,
                        "amount": "0.00",
                        "unassignedBills": 0,
                        "unassignedAmount": "0.00",
                        "billNos": [],
                        "readAt": "2026-04-20T05:00:00Z",
                    },
                },
            }

    run, _, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-03"}),
            {"action": "FINAL", "answer": "当前没有未缴账单。"},
        ],
        Empty(),
    )
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1 and run.model_calls == 2
    assert run.progress().unpaidResult.bills == 0


@pytest.mark.asyncio
async def test_forced_terminal_after_six_reads_and_no_seventh_model_send():
    replies = []
    for _ in range(6):
        replies.extend(["invalid", tool("fin.bills.unpaid_query")])
    run, model, tools = await exercise(replies)
    assert run.status == "SUCCEEDED" and len(tools.calls) == 6 and len(model.prompts) == 12
    assert "步数上限" in run.answer and "100.00" in run.answer
    run, model, _ = await exercise(["invalid"], initialize=lambda r: setattr(r, "model_calls", 13))
    assert run.failure_code == "MODEL_BUDGET" and len(model.prompts) == 1 and run.model_calls == 14


@pytest.mark.asyncio
async def test_departed_deployment_or_forbidden_authority_cannot_lead_to_another_send():
    from model_gateway.deployment import DeploymentChanged
    from tool_client.errors import ToolClientError, ToolErrorCode

    def rotated(run):
        if run.observations:
            raise DeploymentChanged()

    run, model, _ = await exercise([tool("fin.collection.tasks")], guard=rotated)
    assert run.failure_code == "DEPLOYMENT_CHANGED" and len(model.prompts) == 1

    class Revoked(Tools):
        async def business_call(self, *a, **kwargs):
            raise ToolClientError(ToolErrorCode.FORBIDDEN, "private", status_code=403)

    run, model, _ = await exercise([tool("fin.collection.tasks")], Revoked())
    assert run.failure_code == "ACCESS_CHANGED" and len(model.prompts) == 1


def test_observation_projection_bounds_logical_rows_and_total_characters():
    from agents.staffassistant.queryloop.contracts import Observation, TraceStep
    from agents.staffassistant.queryloop.prompt import project_result, render_observations

    raw = {
        "items": [{"no": f"row{i}"} for i in range(30)],
        "unpaidResult": {"private": "only for UI"},
    }
    projected = json.loads(project_result(raw, 30))
    assert (
        projected["truncated"]
        and projected["total"] == 30
        and len(projected["data"]["items"]) == 20
    )
    assert "unpaidResult" not in projected["data"] and len(raw["items"]) == 30
    steps = tuple(
        Observation(
            step=TraceStep(
                stepNo=i,
                toolId="fin.collection.tasks",
                argsDigest="a" * 64,
                durationMs=0,
                status="OK",
            ),
            rows=20,
            payload=chr(65 + i) * 5500,
        )
        for i in range(1, 7)
    )
    visible = render_observations(steps)
    assert (
        len(visible) <= 12000 and steps[-1].payload in visible and steps[0].payload not in visible
    )
    assert all(f"步骤{i} " in visible for i in range(1, 7))


def test_raw_text_or_a_caller_supplied_system_message_is_not_a_loop_permission():
    from agents.staffassistant.queryloop.prompt import QueryLoopGrant
    from model_gateway.client import ModelGatewayError

    b = submission().binding
    with pytest.raises(ModelGatewayError):
        ApprovedCompletion(b, "QUERY_LOOP", "arbitrary prompt").request()
    with pytest.raises((ValueError, TypeError)):
        QueryLoopGrant(object(), b, "system", "question")


@pytest.mark.parametrize(
    "answer,accepted",
    [
        ("2 人，3 张未缴，合计 240.00 元。", True),
        ("共有 3 人。", False),
        ("未收 3 元。", False),
        ("未收 -240 元。", False),
        ("M007 未缴。", False),
        ("有八百人。", False),
    ],
)
def test_answer_numbers_must_come_from_the_right_kind_of_observation(answer, accepted):
    from agents.staffassistant.queryloop.contracts import Observation, TraceStep
    from agents.staffassistant.queryloop.nodes import grounded_answer
    from agents.staffassistant.queryloop.prompt import project_result

    run = Run(submission(), ToolCatalog.load(), "a" * 64)
    run.observations = [
        Observation(
            step=TraceStep(
                stepNo=1,
                toolId="fin.bills.unpaid_query",
                argsDigest="0" * 64,
                status="OK",
                durationMs=1,
            ),
            rows=3,
            payload=project_result(
                {"people": 2, "bills": 3, "amount": "240.00", "billNos": ["M01", "M02", "M03"]}, 3
            ),
        )
    ]
    assert (grounded_answer(run, answer) == answer) == accepted


@pytest.mark.parametrize(
    "unsupported",
    [
        "李四的 M01 欠费20元",
        "M01 已缴清",
        "没有任何催缴任务",
    ],
)
def test_unverified_subject_polarity_and_missing_tool_are_not_delivered(unsupported):
    from agents.staffassistant.queryloop.contracts import Observation, TraceStep
    from agents.staffassistant.queryloop.nodes import grounded_answer
    from agents.staffassistant.queryloop.prompt import project_result

    run = Run(submission(), ToolCatalog.load(), "a" * 64)
    run.observations = [
        Observation(
            step=TraceStep(
                stepNo=1,
                toolId="fin.bills.unpaid_query",
                argsDigest="e" * 64,
                status="OK",
                durationMs=1,
            ),
            rows=1,
            payload=project_result(
                {
                    "bills": 1,
                    "people": 1,
                    "amount": "20.00",
                    "items": [{"billNo": "M01", "payerName": "张三", "unpaidAmount": "20.00"}],
                },
                1,
            ),
        )
    ]
    answer = grounded_answer(run, unsupported)
    assert answer and unsupported not in answer and "李四" not in answer and "已缴清" not in answer
    assert all(x in answer for x in ("M01", "张三", "20", "未查询", "催缴"))


def test_complete_summary_reports_the_correct_metric_and_truncation_for_each_tool():
    from agents.staffassistant.queryloop.contracts import Observation, TraceStep
    from agents.staffassistant.queryloop.facts import verified_answer
    from agents.staffassistant.queryloop.prompt import project_result

    def observation(no, identifier, rows, data):
        return Observation(
            step=TraceStep(
                stepNo=no, toolId=identifier, argsDigest="c" * 64, status="OK", durationMs=0
            ),
            rows=rows,
            payload=project_result(data, rows),
        )

    sources = [
        observation(
            1,
            "fin.bills.collection_summary",
            1,
            {
                "period": "2026-03",
                "registeredAmount": "100.00",
                "adjustedAmount": "20.00",
                "netAmount": "80.00",
            },
        ),
        observation(
            2,
            "fin.collection.tasks",
            25,
            {"items": [{"billNo": f"M{i:02}", "status": "PAUSED", "stage": 1} for i in range(25)]},
        ),
    ]
    tools = ["fin.bills.collection_summary", "fin.collection.tasks"]
    answer = verified_answer("本月净收100元，两项均已完成。", sources, tools)
    assert all(
        v in answer
        for v in (
            "登记 100.00 元",
            "冲减 20.00 元",
            "净收 80.00 元",
            "共 25 条",
            "20 行",
            "已暂停",
            "M19",
        )
    )
    assert all(v not in answer for v in ("本月净收100元", "两项均已完成", "M24", "未缴物业费"))
    assert len(answer) <= 2000


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "reply,code",
    [
        ({"allowed": False}, "ACCESS_CHANGED"),
        ({"allowed": "true"}, "PERMISSION_UNAVAILABLE"),
        ({}, "PERMISSION_UNAVAILABLE"),
        ({"allowed": True, "other": None}, "PERMISSION_UNAVAILABLE"),
    ],
)
async def test_permission_response_must_be_an_explicit_current_grant(reply, code):
    class PermissionOnly(Tools):
        async def call(self, method, path, body, *, agent_run_id):
            assert method == "POST" and path == "/internal/agent-tools/staff-query-permission"
            return reply

    run, model, tools = await exercise([], PermissionOnly())
    assert (
        run.failure_code == code
        and run.model_calls == 0
        and model.prompts == []
        and tools.calls == []
    )
    assert run.progress().steps == ()


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "first_decision,expected_steps",
    [
        (tool("fin.bills.unpaid_query", {"period": "2026-03"}), 1),
        ("malformed", 0),
    ],
)
async def test_live_authority_revoked_before_each_send(first_decision, expected_steps):
    from tool_client.errors import ToolClientError, ToolErrorCode

    class RevokedOnSecond(Tools):
        def __init__(self):
            super().__init__()
            self.checks = []

        async def call(self, method, path, body, *, agent_run_id):
            if path == "/internal/agent-tools/staff-query-permission":
                self.checks.append(body)
                if len(self.checks) > 1:
                    raise ToolClientError(ToolErrorCode.FORBIDDEN, "private", status_code=403)
                return {"allowed": True}
            return await super().call(method, path, body, agent_run_id=agent_run_id)

    tools = RevokedOnSecond()
    run, model, _ = await exercise(
        [first_decision, {"action": "FINAL", "answer": "unverified"}], tools
    )
    assert run.failure_code == "ACCESS_CHANGED" and len(model.prompts) == 1 and run.model_calls == 1
    assert len(tools.calls) == len(run.progress().steps) == expected_steps
    assert len(tools.checks) == 2
    assert all(
        set(check) == {"turnId", "tenantId", "communityId", "actorId"} for check in tools.checks
    )
