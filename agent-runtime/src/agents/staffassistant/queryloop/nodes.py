"""The two LangGraph nodes; Java alone executes ledger reads."""

import re
import time
from collections.abc import Callable, Mapping
from contextlib import nullcontext
from typing import Any, Protocol, TypedDict, cast

from pydantic import ValidationError

from agents.staffassistant.finance_intent import interpret
from agents.staffassistant.queryloop.contracts import (
    MAX_MODEL_CALLS,
    SUMMARY_PROMPT_VERSION,
    ActiveTool,
    ClarifyDecision,
    DecisionKind,
    FinalDecision,
    ModelCallRecord,
    Observation,
    StepStatus,
    ToolDecision,
    TraceStep,
    UnpaidResult,
    digest,
    parse_decision,
    strict_load,
)
from agents.staffassistant.queryloop.demo import (
    ambiguous_billing_reference,
    capability_answer,
    fixed_collection_question,
    incomplete_collection_query,
    is_month_request,
    needs_narrower_bill_set,
    non_query_guidance,
    recent_months,
    required_clarification,
    scoped_decision,
    support_domain_guidance,
    unanswerable_follow_up,
    unsupported_guidance,
)
from agents.staffassistant.queryloop.facts import verified_answer
from agents.staffassistant.queryloop.native import parse_native_decision
from agents.staffassistant.queryloop.pricing import TokenPrice
from agents.staffassistant.queryloop.prompt import _grant, project_result
from agents.staffassistant.queryloop.state import Run
from agents.staffassistant.queryloop.summary import summary_grant, summary_selection
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import Completion, FinishReason, ModelBinding
from model_gateway.deployment import DeploymentChanged, DeploymentUnavailable
from model_gateway.observability import capture_model_calls
from model_gateway.schemas import ErrorCategory, ModelCallObservation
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
        answer, run.observations, (t.id for t in run.catalog.for_roles(run.request.effective_roles))
    )


class Nodes:
    def __init__(
        self, gateway: Gateway, executor: Executor, verify: Callable[[Run], None],
        verify_summary: Callable[[Run, ModelBinding], None] | None = None,
        *, prices: Mapping[str, TokenPrice] | None = None,
    ):
        self.gateway = gateway
        self.executor = executor
        self.verify = verify
        self.verify_summary = verify_summary
        self.prices = prices if prices is not None else {}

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
            if exc.status_code == 429:
                run.fail("RATE_LIMITED", "查询额度暂时用完，请稍后重试。")
                return False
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

    async def summarize(self, run: Run) -> None:
        request = run.request
        binding = request.summary_binding
        context = request.conversationContext
        if (
            not run.running
            or binding is None
            or context is None
            or run.summary_indexes is not None
            or run.model_calls >= run.model_call_limit - 2
        ):
            return
        if not request.clarifyEnabled and self._guide_without_card(run):
            return
        if self.verify_summary is not None:
            try:
                self.verify_summary(run, binding)
            except (DeploymentChanged, DeploymentUnavailable):
                return
        if not await self._may_send(run) or not run.running:
            return
        permission = ApprovedCompletion(binding, "QUERY_LOOP_SUMMARY", summary_grant(request))
        prior_records = len(run.model_call_records)
        try:
            result = await self._complete(run, permission)
        except ModelGatewayError:
            return
        if not run.running:
            return
        selection = (
            summary_selection(result, len(context.recentTurns))
            if result.model_id == binding.model_id else None
        )
        if selection is not None:
            run.summary_source_indexes = selection
        elif len(run.model_call_records) > prior_records:
            record = run.model_call_records[-1]
            run.model_call_records[-1] = record.model_copy(update={"invalidOutput": True})

    async def reason(self, state: State) -> dict[str, object]:
        run = state["run"]
        if not run.running:
            return {"decision": None}
        if len(run.observations) >= run.catalog.max_steps:
            run.finish(run.limited("已达到本轮查询步数上限"))
            return {"decision": None}
        if run.request.demo_mode and not run.request.clarifyEnabled:
            if self._guide_without_card(run):
                return {"decision": None}
        tool_rejected = False
        for attempt in range(2):
            if not run.running:
                return {"decision": None}
            if run.model_calls >= run.model_call_limit:
                run.fail("MODEL_BUDGET", "已达到本轮模型调用上限，请重新提问。")
                return {"decision": None}
            if not await self._may_send(run) or not run.running:
                return {"decision": None}
            try:
                self.verify(run)
            except (DeploymentChanged, DeploymentUnavailable):
                run.fail("DEPLOYMENT_CHANGED", "当前模型部署已变更，请重新验证型号后重试。")
                return {"decision": None}
            grant = _grant(
                run.request, run.catalog, tuple(run.observations), correcting=attempt > 0,
                summary_indexes=run.summary_indexes,
            )
            permission = ApprovedCompletion(run.request.binding, "QUERY_LOOP", grant)
            prior_records = len(run.model_call_records)
            try:
                result = await self._complete(run, permission)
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
                if exc.category == ErrorCategory.RATE_LIMITED:
                    run.fail("RATE_LIMITED", run.limited("模型请求暂时达到限额"))
                else:
                    run.fail(code, "模型服务未能完成本次查询，可查看已完成的步骤。")
                return {"decision": None}
            if not run.running:
                return {"decision": None}
            if run.request.nativeTools:
                decision = parse_native_decision(
                    result,
                    run.catalog.for_roles(run.request.effective_roles),
                    clarify_enabled=run.request.clarifyEnabled,
                )
            else:
                decision = parse_decision(
                    result.text if result.finish_reason == "stop" else None,
                    clarify_enabled=run.request.clarifyEnabled,
                )
            accepted, tool = self._apply_decision(run, decision)
            if (
                not accepted
                and isinstance(decision, ToolDecision)
                and required_clarification(run.request) is not None
            ):
                tool_rejected = True
            if len(run.model_call_records) > prior_records:
                record = run.model_call_records[-1]
                kind: DecisionKind | None = decision.action if decision else None
                if run.clarification is not None:
                    kind = "CLARIFY"
                fields = record.model_dump() | {
                    "stepNo": len(run.observations) + 1 if tool is not None else None,
                    "decisionKind": kind,
                    "invalidOutput": not accepted,
                }
                run.model_call_records[-1] = ModelCallRecord.model_validate(fields)
            if accepted:
                return {"decision": tool}
        if run.request.demo_mode and not run.observations:
            field = required_clarification(run.request)
            if tool_rejected and field is not None and run.request.clarifyEnabled:
                options = ["15", "30"] if field == "minArrearsDays" else recent_months(
                    run.request.asOfDate
                )
                run.clarify(field, options)
                return {"decision": None}
            if (guidance := non_query_guidance(run)) is not None:
                run.finish(guidance)
                return {"decision": None}
            if isinstance(decision, FinalDecision) and unanswerable_follow_up(run):
                # 只有“追问词 + 无业务标记”的超范围问题落确定性引导；其他无证据 FINAL
                # 仍按无效输出处理，避免放宽既有的可核实性边界。
                run.finish(unsupported_guidance(run))
                return {"decision": None}
        run.fail("INVALID_MODEL_OUTPUT", "本轮未能确认模型输出，请重试。")
        return {"decision": None}

    async def _complete(self, run: Run, permission: ApprovedCompletion) -> Completion:
        run.model_calls += 1
        capture = (
            capture_model_calls(
                lambda observation: self._record_attempt(run, permission, observation)
            )
            if run.request.audit_model_calls else nullcontext()
        )
        with capture:
            return await self.gateway.complete(permission, agent_run_id=str(run.request.turnId))

    def _record_attempt(
        self, run: Run, permission: ApprovedCompletion, observation: ModelCallObservation,
    ) -> None:
        if (
            observation.agent_run_id != str(run.request.turnId)
            or observation.model != permission.binding.model_id
            or observation.model_config_revision != permission.binding.config_revision
            or len(run.model_call_records) >= MAX_MODEL_CALLS
        ):
            return
        reason = observation.finish_reason
        summary = permission.template == "QUERY_LOOP_SUMMARY"
        price = self.prices.get(observation.model)
        estimate = price.estimate_micros(
            observation.prompt_tokens, observation.completion_tokens
        ) if price is not None else None
        run.model_call_records.append(
            ModelCallRecord(
                callNo=len(run.model_call_records) + 1,
                modelId=observation.model,
                promptVersion=SUMMARY_PROMPT_VERSION if summary else run.request.prompt_version,
                inputTokens=observation.prompt_tokens,
                outputTokens=observation.completion_tokens,
                latencyMs=observation.latency_ms,
                finishReason=cast(FinishReason, reason)
                if reason in ("stop", "tool_calls", "length", "content_filter", "error")
                else None,
                invalidOutput=observation.error_category == ErrorCategory.INVALID_MODEL_OUTPUT,
                startedOffsetMs=run.started_offset(observation.started_monotonic),
                purpose="SUMMARY" if summary else None,
                estimatedCostMicrosCny=estimate,
            )
        )

    @staticmethod
    def _guide_without_card(run: Run) -> bool:
        if run.observations:
            if not needs_narrower_bill_set(run):
                return False
            run.fail("SOURCE_UNAVAILABLE", "请在新问题中补充逾期天数下限，以缩小查询范围。")
            return True
        field = required_clarification(run.request)
        if field == "period" or ambiguous_billing_reference(run.request):
            run.finish("请在新问题中说明要查询的账期，或选择可核对的账单查询结果。")
            return True
        if field == "minArrearsDays":
            run.finish("请在新问题中说明逾期天数下限。")
            return True
        return False

    @staticmethod
    def _apply_decision(
        run: Run, decision: ToolDecision | FinalDecision | ClarifyDecision | None
    ) -> tuple[bool, ToolDecision | None]:
        if run.request.demo_mode and not run.observations:
            if isinstance(decision, FinalDecision) and (capabilities := capability_answer(run)):
                run.finish(capabilities)
                return True, None
            field = required_clarification(run.request)
            if (
                field is None
                and isinstance(decision, ClarifyDecision)
                and ambiguous_billing_reference(run.request)
            ):
                field = "period"
            if field is not None:
                if isinstance(decision, ClarifyDecision) and decision.field == field:
                    options = ["15", "30"]
                    if field == "period":
                        options = list(dict.fromkeys(decision.options)) or recent_months(
                            run.request.asOfDate
                        )
                    run.clarify(field, options)
                    return True, None
                if (
                    field == "period"
                    and isinstance(decision, FinalDecision)
                    and is_month_request(decision.answer)
                ):
                    run.clarify(field, recent_months(run.request.asOfDate))
                    return True, None
                return False, None
            if isinstance(decision, FinalDecision):
                # Admitted history can resolve a reference but cannot supply current facts.
                if guidance := support_domain_guidance(run.request.question):
                    run.finish(guidance)
                    return True, None
                return False, None
        if isinstance(decision, ClarifyDecision) and run.observations:
            if decision.field != "minArrearsDays" or not needs_narrower_bill_set(run):
                return False, None
            run.clarify(decision.field, ["15", "30"])
            return True, None
        final = decision.answer if isinstance(decision, FinalDecision) else None
        if (
            run.request.demo_mode
            and isinstance(decision, ToolDecision)
            and decision.tool_id == "fin.collection.tasks"
            and run.unpaid is not None
            and (days := interpret(run.request.question).days) is not None
        ):
            # A threshold-only follow-up is complete once Java has applied that threshold.
            # Leave the model proposal in the audit without creating a tool step.
            unpaid = next(
                (row for row in reversed(run.observations)
                 if row.step.toolId == "fin.bills.unpaid_query"),
                None,
            )
            if unpaid is None or unpaid.step.status != "OK":
                return False, None
            filters = (strict_load(unpaid.payload).get("data") or {}).get("filters")
            if not isinstance(filters, dict) or filters.get("minArrearsDays") != days:
                return False, None
            final = ""
        if final is not None:
            if run.request.demo_mode and incomplete_collection_query(run):
                return False, None
            answer = grounded_answer(run, final)
            if run.status != "RUNNING":
                return True, None
            if answer is None:
                return False, None
            run.finish(answer)
            return True, None
        if isinstance(decision, ToolDecision):
            if run.request.demo_mode:
                if (
                    fixed_collection_question(run.request)
                    and decision.tool_id != "fin.collection.tasks"
                ):
                    return False, None
                decision = scoped_decision(run, decision)
                if decision is None:
                    run.fail(
                        "SOURCE_UNAVAILABLE", "请重新选择可查看且单号完整的未缴账单查询结果。"
                    )
                    return True, None
            return True, decision
        return False, None

    async def execute(self, state: State) -> dict[str, object]:
        run, decision = state["run"], state["decision"]
        if not run.running:
            return {"decision": None}
        assert decision is not None
        start = time.monotonic()
        number = len(run.observations) + 1
        arguments = decision.arguments
        args_digest = digest(arguments)
        allowed = next(
            (
                t
                for t in run.catalog.for_roles(run.request.effective_roles)
                if t.id == decision.tool_id
            ),
            None,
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
                run.active_tool = ActiveTool(stepNo=number, toolId=tool_id)
                try:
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
                finally:
                    run.active_tool = None
                if not run.running:
                    return {"decision": None}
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
                requested_ids = arguments.get("billNos")
                if (
                    run.request.demo_mode
                    and tool_id == "fin.collection.tasks"
                    and isinstance(requested_ids, list)
                ):
                    if any(
                        not isinstance(row, dict) or row.get("billNo") not in requested_ids
                        for row in data.get("items", [])
                    ):
                        raise ValueError("Collection response outside requested bill set")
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
                elif exc.status_code == 429:
                    fatal = "RATE_LIMITED"
            except (KeyError, ValueError, TypeError, RecursionError, ValidationError):
                status, payload = "TOOL_ERROR", "工具返回格式无效"
        if not run.running:
            return {"decision": None}
        step = TraceStep(
            stepNo=number,
            toolId=tool_id,
            argsDigest=args_digest,
            status=status,
            durationMs=max(0, round((time.monotonic() - start) * 1000)),
            promptVersion=run.request.prompt_version,
            startedOffsetMs=run.started_offset(start),
        )
        run.observations.append(Observation(step=step, rows=rows, payload=payload))
        if status == "OK":
            run.consecutive_failures = 0
        else:
            run.failed_actions.add(key)
            run.consecutive_failures += 1
        if fatal == "RATE_LIMITED":
            run.fail(fatal, run.limited("当前会话暂时达到工具查询限额"))
        elif fatal:
            run.fail(fatal, "当前任务已失去执行许可，请重新核验。")
        elif run.consecutive_failures >= 2:
            run.fail("TOOL_FAILURES", run.limited("工具连续两次未能完成读取"))
        return {"decision": None}
