"""The two LangGraph nodes; Java alone executes ledger reads."""

import re
import time
from collections.abc import Callable
from typing import Any, Protocol, TypedDict

from pydantic import ValidationError

from agents.staffassistant.queryloop.contracts import (
    FinalDecision,
    Observation,
    StepStatus,
    ToolDecision,
    TraceStep,
    UnpaidResult,
    digest,
    parse_decision,
)
from agents.staffassistant.queryloop.facts import verified_answer
from agents.staffassistant.queryloop.prompt import _grant, project_result
from agents.staffassistant.queryloop.state import Run
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import Completion
from model_gateway.deployment import DeploymentChanged, DeploymentUnavailable
from model_gateway.schemas import ErrorCategory
from model_gateway.staff_templates import ApprovedCompletion
from tool_client.errors import ToolClientError, ToolErrorCode


class Gateway(Protocol):
    async def complete(
        self, permission: ApprovedCompletion, *, agent_run_id: str
    ) -> Completion: ...


class Executor(Protocol):
    async def call(
        self, method: str, path: str, body: dict[str, Any], *, agent_run_id: str
    ) -> dict[str, Any]: ...


class State(TypedDict):
    run: Run
    decision: ToolDecision | None


_UNOBSERVED_NUMBER = re.compile(
    r"[0-9]|[零〇一二两三四五六七八九十百千万亿点]+(?:个人|人|位|张|套|元|笔)"
)


def grounded_answer(run: Run, answer: str) -> str | None:
    successful = [o for o in run.observations if o.step.status == "OK"]
    if not successful:
        if run.observations:
            run.fail("NO_QUERY_RESULT", "本轮没有成功读取业务数据，请核对范围后重试。")
        elif answer.rstrip().endswith(("？", "?")) and any(
            word in answer for word in ("月份", "账期", "哪个月")
        ):
            return "请问要查哪个月份或账期？"
        elif _UNOBSERVED_NUMBER.search(answer):
            return None
        # With no business evidence the model may clarify, but cannot publish a person's
        # name, address, amount or a claim that an empty ledger was actually observed.
        if "月份" in answer or "账期" in answer:
            return "请问要查哪个月份或账期？"
        return "尚未取得可核实的业务数据，请说明需要查询的账期或业务。"

    # An unresolved failed read cannot be described as a successful empty result.
    latest = {o.step.toolId: o.step.status for o in run.observations}
    if any(status != "OK" for status in latest.values()):
        run.fail("INCOMPLETE_QUERY", run.limited("部分工具未能取得有效结果"))
        return None

    return verified_answer(
        answer, run.observations, (t.id for t in run.catalog.for_role(run.request.role))
    )


class Nodes:
    def __init__(self, gateway: Gateway, executor: Executor, verify: Callable[[Run], None]):
        self.gateway = gateway
        self.executor = executor
        self.verify = verify

    async def _may_send(self, run: Run) -> bool:
        req = run.request
        try:
            reply = await self.executor.call(
                "POST",
                "/internal/agent-tools/staff-query-permission",
                {
                    "turnId": str(req.turnId),
                    "tenantId": str(req.tenantId),
                    "communityId": str(req.communityId),
                    "actorId": str(req.actorId),
                },
                agent_run_id=str(req.turnId),
            )
        except ToolClientError as exc:
            denied = exc.status_code in (401, 403)
            run.fail(
                "ACCESS_CHANGED" if denied else "PERMISSION_UNAVAILABLE",
                "当前任务已失去执行许可。" if denied else "暂时无法重新确认权限，本轮已停止。",
            )
            return False
        if type(reply) is not dict or set(reply) != {"allowed"} or reply["allowed"] is not True:
            run.fail(
                "ACCESS_CHANGED"
                if isinstance(reply, dict) and reply.get("allowed") is False
                else "PERMISSION_UNAVAILABLE",
                "未取得当前轮次的有效模型调用许可。",
            )
            return False
        return True

    async def reason(self, state: State) -> dict[str, object]:
        run = state["run"]
        if run.status != "RUNNING":
            return {"decision": None}
        if len(run.observations) >= run.catalog.max_steps:
            run.finish(run.limited("已达到本轮查询步数上限"))
            return {"decision": None}
        for attempt in range(2):
            if run.model_calls >= 2 * run.catalog.max_steps + 2:
                run.fail("MODEL_BUDGET", "已达到本轮模型调用上限，请重新提问。")
                return {"decision": None}
            if not await self._may_send(run):
                return {"decision": None}
            try:
                self.verify(run)
            except (DeploymentChanged, DeploymentUnavailable):
                run.fail("DEPLOYMENT_CHANGED", "当前模型部署已变更，请重新验证型号后重试。")
                return {"decision": None}
            grant = _grant(
                run.request, run.catalog, tuple(run.observations), correcting=attempt > 0
            )
            permission = ApprovedCompletion(run.request.binding, "QUERY_LOOP", grant)
            run.model_calls += 1
            try:
                result = await self.gateway.complete(
                    permission, agent_run_id=str(run.request.turnId)
                )
            except ModelGatewayError as exc:
                if exc.category == ErrorCategory.INVALID_MODEL_OUTPUT:
                    continue
                code = exc.category.value
                if exc.category == ErrorCategory.TIMEOUT or (
                    exc.category == ErrorCategory.PROVIDER_ERROR and exc.status_code is None
                ):
                    code = "RESULT_UNKNOWN"
                if exc.status_code in (401, 403):
                    code = "PROVIDER_AUTH"
                run.fail(code, "模型服务未能完成本次查询，可查看已完成的步骤。")
                return {"decision": None}
            decision = parse_decision(result.text if result.finish_reason == "stop" else None)
            if isinstance(decision, FinalDecision):
                answer = grounded_answer(run, decision.answer)
                if run.status != "RUNNING":
                    return {"decision": None}
                if answer is None:
                    continue
                run.finish(answer)
                return {"decision": None}
            if isinstance(decision, ToolDecision):
                return {"decision": decision}
        run.fail("INVALID_MODEL_OUTPUT", "本轮未能确认模型输出，请重试。")
        return {"decision": None}

    async def execute(self, state: State) -> dict[str, object]:
        run, decision = state["run"], state["decision"]
        assert decision is not None and run.status == "RUNNING"
        start = time.monotonic()
        number = len(run.observations) + 1
        arguments = decision.arguments
        args_digest = digest(arguments)
        allowed = next(
            (t for t in run.catalog.for_role(run.request.role) if t.id == decision.tool_id), None
        )
        tool_id = allowed.id if allowed else "unregistered"
        key = (tool_id, args_digest)
        status: StepStatus
        rows = 0
        fatal = None
        if allowed is None or not allowed.accepts(arguments):
            status, payload = "REJECTED", "工具或参数不在授权目录内"
        elif key in run.failed_actions:
            status, payload = "REJECTED", "相同参数的工具读取已经失败"
        else:
            try:
                self.verify(run)
                if tool_id == "fin.bills.unpaid_query":
                    # Java binds the most recently attempted filters. Never pair an older financial
                    # snapshot with a later unavailable or invalid tool reply.
                    run.unpaid = None
                raw = await self.executor.call(
                    "POST",
                    "/internal/agent-tools/staff-query/" + tool_id,
                    {
                        "turnId": str(run.request.turnId),
                        "tenantId": str(run.request.tenantId),
                        "communityId": str(run.request.communityId),
                        "actorId": str(run.request.actorId),
                        "stepNo": number,
                        "arguments": arguments,
                    },
                    agent_run_id=str(run.request.turnId),
                )
                count = raw.get("rows")
                data = raw.get("data")
                if type(count) is not int or count < 0 or not isinstance(data, dict):
                    raise ValueError("Invalid query response")
                if tool_id == "fin.bills.unpaid_query":
                    unpaid = UnpaidResult.model_validate(data["unpaidResult"])
                    if count != unpaid.bills:
                        raise ValueError("Inconsistent unpaid row count")
                    data = dict(
                        data,
                        people=unpaid.people,
                        bills=unpaid.bills,
                        amount=unpaid.amount,
                        unassignedBills=unpaid.unassignedBills,
                        unassignedAmount=unpaid.unassignedAmount,
                    )
                if "items" in data and not isinstance(data["items"], list):
                    raise ValueError("Invalid item collection")
                payload = project_result(data, count)
                if tool_id == "fin.bills.unpaid_query":
                    run.unpaid = unpaid
                rows = count
                status = "OK"
            except (DeploymentChanged, DeploymentUnavailable):
                status, payload, fatal = "REJECTED", "模型部署已变更", "DEPLOYMENT_CHANGED"
            except ToolClientError as exc:
                status = (
                    "REJECTED"
                    if exc.code
                    in (
                        ToolErrorCode.FORBIDDEN,
                        ToolErrorCode.UNAUTHENTICATED,
                        ToolErrorCode.INVALID_INPUT,
                    )
                    or exc.status_code in (400, 422)
                    else "TOOL_ERROR"
                )
                payload = exc.code.value
                if exc.status_code in (401, 403):
                    fatal = "ACCESS_CHANGED"
            except (KeyError, ValueError, TypeError, RecursionError, ValidationError):
                status, payload = "TOOL_ERROR", "工具返回格式无效"
        step = TraceStep(
            stepNo=number,
            toolId=tool_id,
            argsDigest=args_digest,
            status=status,
            durationMs=max(0, round((time.monotonic() - start) * 1000)),
        )
        run.observations.append(Observation(step=step, rows=rows, payload=payload))
        if status == "OK":
            run.consecutive_failures = 0
        else:
            run.failed_actions.add(key)
            run.consecutive_failures += 1
        if fatal:
            run.fail(fatal, "当前任务已失去执行许可，请重新核验。")
        elif run.consecutive_failures >= 2:
            run.fail("TOOL_FAILURES", run.limited("工具连续两次未能完成读取"))
        return {"decision": None}
