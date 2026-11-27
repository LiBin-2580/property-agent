"""Actual LangGraph turns with deterministic model decisions and the deployed tool catalog."""

import json
from uuid import uuid4

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import VERSION, TurnInput
from agents.staffassistant.queryloop.demo import required_clarification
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
        "catalogVersion": VERSION,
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


def test_multi_role_union_exposes_both_roles_tools():
    request = submission(role="ROLE-003", roles=["ROLE-003", "ROLE-002"])
    ids = [t.id for t in ToolCatalog.load().for_roles(request.effective_roles)]
    assert ids == [
        "fin.bills.unpaid_query",
        "fin.bills.collection_summary",
        "fin.bills.query",
        "fin.arrears.query",
        "fin.charge_standard.query",
        "fin.collection.tasks",
        "ops.approval.query",
        "kb.article.search",
        "wo.work_order.overview",
        "cs.conversation.overview",
    ]


def test_admitted_roles_must_include_the_primary_role():
    with pytest.raises(ValueError):
        submission(role="ROLE-003", roles=["ROLE-002"])


@pytest.mark.asyncio
async def test_work_order_and_conversation_write_ids_are_never_registered():
    catalog = ToolCatalog.load()
    registered = {t.id for t in catalog.tools}
    for write_id in (
        "wo.work_order.assign",
        "wo.work_order.create",
        "wo.work_order.complete",
        "cs.conversation.takeover",
        "cs.conversation.reply",
    ):
        assert write_id not in registered
    run, _, tools = await exercise(
        [
            tool("wo.work_order.assign", {}),
            {"action": "FINAL", "answer": "写操作需在工单页由人执行。"},
        ],
        request=submission(role="ROLE-002"),
    )
    assert not tools.calls
    assert any(step.status == "REJECTED" for step in run.progress().steps)


@pytest.mark.asyncio
async def test_customer_service_reads_work_order_overview_only():
    class WorkOrderTools(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            self.calls.append((path, body))
            return {
                "rows": 1,
                "data": {
                    "total": 1,
                    "overdueCount": 1,
                    "incompleteTimeFactCount": 0,
                    "dailyCreatedTrend": [{"date": "2026-04-20", "count": 1}],
                    "items": [
                        {
                            "workOrderNo": "WO-1",
                            "category": "REPAIR",
                            "status": "PENDING_ASSIGNMENT",
                            "riskLevel": "NORMAL",
                            "cancelRequested": False,
                            "expectedCompletionAt": None,
                            "createdAt": "2026-04-20T01:00:00Z",
                            "updatedAt": "2026-04-20T01:00:00Z",
                            "assignmentState": "UNASSIGNED",
                        }
                    ],
                    "truncated": False,
                },
            }

    tools = WorkOrderTools()
    run, _, _ = await exercise(
        [
            tool("wo.work_order.overview", {}),
            {"action": "FINAL", "answer": "当前有 1 条工单，WO-1 待派单。"},
        ],
        tools,
        request=submission(role="ROLE-002"),
    )
    assert run.status == "SUCCEEDED" and not run.failure_code
    assert tools.calls[0][0].endswith("wo.work_order.overview")
    assert "WO-1" in run.answer


class SupportTools(Tools):
    async def business_call(self, method, path, body, *, agent_run_id):
        self.calls.append((path, body))
        if path.endswith("cs.conversation.overview"):
            return {
                "rows": 10,
                "data": {
                    "statDate": "2026-04-20",
                    "timeZone": "Asia/Shanghai",
                    "totalCount": 10,
                    "openCount": 3,
                    "humanTakeoverCount": 2,
                    "resolvedCount": 5,
                    "unansweredCount": 2,
                    "firstResponseMedianSeconds": 12.5,
                    "firstResponseSampleCount": 4,
                    "sourceCounts": {"OWNER_WEB": 6, "WECHAT": 4},
                },
            }
        return {
            "rows": 1,
            "data": {
                "total": 1,
                "overdueCount": 1,
                "incompleteTimeFactCount": 0,
                "dailyCreatedTrend": [],
                "items": [
                    {
                        "workOrderNo": "WO-1",
                        "category": "REPAIR",
                        "status": "PENDING_ASSIGNMENT",
                        "riskLevel": "NORMAL",
                        "cancelRequested": False,
                        "expectedCompletionAt": None,
                        "createdAt": "2026-04-20T01:00:00Z",
                        "updatedAt": "2026-04-20T01:00:00Z",
                        "assignmentState": "UNASSIGNED",
                    }
                ],
                "truncated": False,
            },
        }


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("question", "tool_id"),
    [
        ("今天有多少逾期工单", "wo.work_order.overview"),
        ("待派单的紧急工单有哪些", "wo.work_order.overview"),
        ("今天有多少报修", "wo.work_order.overview"),
        ("帮我查工单", "wo.work_order.overview"),
        ("工单现在是什么状态", "wo.work_order.overview"),
        ("工单今天是什么情况", "wo.work_order.overview"),
        ("客服你好，帮我查工单", "wo.work_order.overview"),
        ("今天的会话积压和首次响应情况怎么样？", "cs.conversation.overview"),
        ("今天人工接管的已解决会话有多少", "cs.conversation.overview"),
        ("客服今天咨询量", "cs.conversation.overview"),
        ("客服会话量", "cs.conversation.overview"),
        ("会话现在是什么情况", "cs.conversation.overview"),
        ("你好客服，今天有多少未回复会话", "cs.conversation.overview"),
        ("找客服查一下今天的会话", "cs.conversation.overview"),
        ("工单概况", "wo.work_order.overview"),
        ("工单总数", "wo.work_order.overview"),
        ("工单数量", "wo.work_order.overview"),
        ("工单列表", "wo.work_order.overview"),
        ("工单明细", "wo.work_order.overview"),
        ("工单状态", "wo.work_order.overview"),
        ("工单状态有哪些", "wo.work_order.overview"),
        ("工单有什么状态", "wo.work_order.overview"),
        ("工单有哪几种状态", "wo.work_order.overview"),
        ("已完成工单", "wo.work_order.overview"),
        ("待完成工单", "wo.work_order.overview"),
        ("工单完成率", "wo.work_order.overview"),
        ("工单取消率", "wo.work_order.overview"),
        ("工单派单率", "wo.work_order.overview"),
        ("工单接单量", "wo.work_order.overview"),
        ("完成工单列表", "wo.work_order.overview"),
        ("帮我算一下工单完成率", "wo.work_order.overview"),
        ("帮我看下工单完成率", "wo.work_order.overview"),
        ("工单是什么时候创建的", "wo.work_order.overview"),
        ("工单是什么时间", "wo.work_order.overview"),
        ("工单有哪几种分类", "wo.work_order.overview"),
        ("工单有哪几种类型", "wo.work_order.overview"),
        ("工单是什么分类", "wo.work_order.overview"),
        ("工单是什么类型", "wo.work_order.overview"),
        ("工单是什么情况", "wo.work_order.overview"),
        ("工单是什么进度", "wo.work_order.overview"),
        ("客服是什么情况", "cs.conversation.overview"),
        ("会话是什么情况", "cs.conversation.overview"),
        ("客服你好，工单是什么时候创建的", "wo.work_order.overview"),
        ("客服你好，工单是什么分类", "wo.work_order.overview"),
        ("客服你好，已完成工单", "wo.work_order.overview"),
        ("你好客服，工单是什么时间", "wo.work_order.overview"),
        ("帮我分析已完成工单", "wo.work_order.overview"),
        ("帮我分析派单", "wo.work_order.overview"),
        ("帮我检查已完成工单", "wo.work_order.overview"),
        ("帮我对比已取消工单", "wo.work_order.overview"),
        ("帮我审阅派单", "wo.work_order.overview"),
        ("帮我复核派单", "wo.work_order.overview"),
        ("帮我浏览派单", "wo.work_order.overview"),
        ("帮我复盘派单", "wo.work_order.overview"),
        ("帮我评价派单", "wo.work_order.overview"),
        ("帮我讲解工单派单", "wo.work_order.overview"),
        ("帮我说明工单派单", "wo.work_order.overview"),
        ("工单是什么级别", "wo.work_order.overview"),
        ("工单是什么等级", "wo.work_order.overview"),
        ("帮我工单复核派单", "wo.work_order.overview"),
        ("帮我工单审阅派单", "wo.work_order.overview"),
        ("帮我工单浏览派单", "wo.work_order.overview"),
        ("帮我工单复盘派单", "wo.work_order.overview"),
        ("帮我工单评价派单", "wo.work_order.overview"),
        ("帮我工单讲解派单", "wo.work_order.overview"),
        ("帮我工单说明派单", "wo.work_order.overview"),
        ("客服你好，帮我审阅派单", "wo.work_order.overview"),
        ("客服你好，帮我复核派单", "wo.work_order.overview"),
        ("客服你好，帮我浏览派单", "wo.work_order.overview"),
        ("客服你好，帮我讲解工单派单", "wo.work_order.overview"),
    ],
)
async def test_support_domain_examples_reach_tools_in_demo_mode(question, tool_id):
    tools = SupportTools()
    run, model, _ = await exercise(
        [tool(tool_id, {}), {"action": "FINAL", "answer": "查询完毕。"}],
        tools,
        request=submission(
            role="ROLE-002", conversationMode=True, question=question
        ),
    )
    assert run.status == "SUCCEEDED" and not run.failure_code
    assert tools.calls[0][0].endswith(tool_id)
    assert model.prompts


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "question",
    [
        "工单是什么",
        "工单怎么派",
        "会话统计怎么用",
        "工单怎么处理",
        "客服怎么联系",
        "客服联系方式",
        "派单规则",
        "工单怎么创建",
        "工单今天怎么处理",
        "客服今天怎么联系",
    ],
)
async def test_support_domain_meta_questions_fall_back_to_guidance(question):
    run, model, tools = await exercise(
        [{"action": "FINAL", "answer": "unused"}],
        request=submission(role="ROLE-002", conversationMode=True, question=question),
    )
    assert run.status == "SUCCEEDED"
    assert model.prompts and not tools.calls
    assert "只读查询" in run.answer and "unused" not in run.answer


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "question",
    [
        "我要报修",
        "帮我报修",
        "帮我派工单",
        "帮我派单",
        "帮我创建工单",
        "帮我提交工单",
        "帮我申请工单",
        "帮我建个工单",
        "给我派个工单",
        "客服你好",
        "找客服",
        "你好客服",
        "客服在线吗",
        "客服在不在",
    ],
)
async def test_support_domain_write_or_contact_final_falls_back_to_guidance(question):
    run, model, tools = await exercise(
        [{"action": "FINAL", "answer": "unused"}],
        request=submission(role="ROLE-002", conversationMode=True, question=question),
    )
    assert run.status == "SUCCEEDED"
    assert model.prompts and not tools.calls
    assert "只读查询" in run.answer and "unused" not in run.answer


@pytest.mark.asyncio
@pytest.mark.parametrize("question", ["工单", "报修", "派单", "会话", "客服"])
async def test_bare_support_nouns_return_guidance(question):
    run, model, tools = await exercise(
        [{"action": "FINAL", "answer": "unused"}],
        request=submission(role="ROLE-002", conversationMode=True, question=question),
    )
    assert run.status == "SUCCEEDED"
    assert not model.prompts and not tools.calls
    assert "只读查询" in run.answer


@pytest.mark.asyncio
async def test_unclassified_support_final_returns_deterministic_guidance():
    run, model, tools = await exercise(
        [{"action": "FINAL", "answer": "unused"}],
        request=submission(role="ROLE-002", conversationMode=True, question="工单帮我看看"),
    )
    assert run.status == "SUCCEEDED"
    assert "只读查询" in run.answer
    assert "unused" not in run.answer
    assert model.prompts and not tools.calls


@pytest.mark.asyncio
async def test_support_follow_up_without_noun_stays_in_support_domain():
    tools = SupportTools()
    run, model, _ = await exercise(
        [tool("wo.work_order.overview", {}), {"action": "FINAL", "answer": "查询完毕。"}],
        tools,
        request=submission(
            role="ROLE-002",
            conversationMode=True,
            question="今天有多少逾期的",
            lastToolId="wo.work_order.overview",
        ),
    )
    assert run.status == "SUCCEEDED" and not run.failure_code
    assert tools.calls[0][0].endswith("wo.work_order.overview")
    assert any(
        "上一轮工具：wo.work_order.overview" in message.content
        for message in model.prompts[0].messages
    )


@pytest.mark.asyncio
async def test_finance_follow_up_still_requires_period():
    tools = SupportTools()
    _, _, _ = await exercise(
        [
            tool("wo.work_order.overview", {}),
            tool("wo.work_order.overview", {}),
            {"action": "FINAL", "answer": "查询完毕。"},
        ],
        tools,
        request=submission(
            role="ROLE-002",
            conversationMode=True,
            question="今天有多少逾期的",
            lastToolId="fin.bills.unpaid_query",
        ),
    )
    assert not tools.calls
    assert required_clarification(
        submission(
            role="ROLE-002",
            conversationMode=True,
            question="今天有多少逾期的",
            lastToolId="fin.bills.unpaid_query",
        )
    ) == "period"
    assert required_clarification(
        submission(
            role="ROLE-002",
            conversationMode=True,
            question="今天有多少逾期的",
            lastToolId="wo.work_order.overview",
        )
    ) is None
