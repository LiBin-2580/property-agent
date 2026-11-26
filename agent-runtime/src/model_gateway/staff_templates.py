"""Closed, finite set of outbound projections for the staff assistant."""

from dataclasses import dataclass
from types import MappingProxyType
from typing import Literal

from agents.staffassistant.queryloop.prompt import QueryLoopGrant
from agents.staffassistant.queryloop.summary import SummaryGrant
from model_gateway.catalog import STAFF_MODEL_CHECK_TOKENS, STAFF_TOOL_OUTPUT_TOKENS
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import CompletionRequest, Message, ModelBinding, ToolCall, ToolSpec
from model_gateway.schemas import ErrorCategory

PUBLIC_QUESTIONS = MappingProxyType(
    {
        "q01": "三月收了多少物业费？",
        "q02": "只看三月账单，截至今天累计收到了多少？",
        "q03": "这个月实际登记了多少收款？以前月份的补缴也算。",
        "q04": "我核对的是四月份开的账单，五月才交的钱也计入四月这批账单。",
        "q05": "月底要对银行进账，只合计本月收到的钱，不看它是哪一期的账单。",
        "q06": "能帮我看看这个季度收款的情况吗？",
        "q07": "只按收款登记日期算上周的实收合计。",
        "q08": "上期那批物业费账单，到现在收回多少了？",
        "q09": "这一期应该收多少物业费？我只看应收标准。",
        "q10": "还有哪些住户没有缴费？",
    }
)


_INSTRUCTIONS = (
    '你是物业收费口径助手，只输出 JSON：{"basis":"枚举值"}。'
    "BILL_PERIOD 表示按账单所属账期累计实际收款，包含以后补缴；"
    "PAYMENT_DATE 按实际收款登记日合计，涵盖不同账期。"
    "问题询问实收，但没有明确时间依据时选 CLARIFY；非实收金额问题（如应收或未缴名单）"
    "选 OUT_OF_SCOPE。不要计算或生成金额、说明或个人信息。"
)


_PROBE_PROMPT = "Return only the exact text P017_OK."
_TOOL_PROMPT = "Call verify_candidate exactly once with an empty JSON object."
_TOOL_DESCRIPTION = "Verify native tool calling without reading or changing business data."


DISPATCH_QUESTION = (
    "Check whether any work orders await assignment. Only if there are pending orders, "
    "list eligible repair staff. Choose one read-only tool with empty arguments per step. "
    "When there is nothing to look up, reply with only FINISH."
)
QUERY_DESCRIPTION = "Check whether work orders await assignment in the authorized community."
CANDIDATES_DESCRIPTION = "List eligible repair staff in the authorized community."


Template = Literal[
    "MODEL_CHECK",
    "CANDIDATE_CHECK",
    "DISPATCH_QUERY",
    "DISPATCH_NEXT",
    "BILLING_EXAMPLE",
    "QUERY_LOOP",
    "QUERY_LOOP_SUMMARY",
]


def _read_tool(name: str, description: str) -> ToolSpec:
    return ToolSpec(
        name=name,
        description=description,
        parameters={"type": "object", "properties": {}, "additionalProperties": False},
    )


@dataclass(frozen=True, slots=True)
class ApprovedCompletion:
    binding: ModelBinding
    template: Template
    argument: bool | str | QueryLoopGrant | SummaryGrant | None = None

    def request(self) -> CompletionRequest:
        """Rebuild a registered projection; callers cannot supply a preformatted request."""
        if type(self.binding) is not ModelBinding:
            raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Invalid template binding")
        if self.template == "QUERY_LOOP" and type(self.argument) is QueryLoopGrant:
            if self.argument.binding != self.binding:
                raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Mismatched loop binding")
            return self.argument.request(self.binding)
        if self.template == "QUERY_LOOP_SUMMARY" and type(self.argument) is SummaryGrant:
            if self.argument.binding != self.binding:
                raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Mismatched summary binding")
            return self.argument.request(self.binding)
        if self.template == "MODEL_CHECK" and self.argument is None:
            return CompletionRequest(
                binding=self.binding,
                messages=(Message(role="user", content=_PROBE_PROMPT),),
                max_output_tokens=STAFF_MODEL_CHECK_TOKENS,
            )
        if self.template == "CANDIDATE_CHECK" and self.argument is None:
            return CompletionRequest(
                binding=self.binding,
                messages=(Message(role="user", content=_TOOL_PROMPT),),
                tools=(_read_tool("verify_candidate", _TOOL_DESCRIPTION),),
                tool_choice="required",
                max_output_tokens=STAFF_TOOL_OUTPUT_TOKENS,
            )
        if self.template == "BILLING_EXAMPLE" and type(self.argument) is str:
            question = PUBLIC_QUESTIONS[self.argument]
            return CompletionRequest(
                binding=self.binding,
                messages=(
                    Message(role="system", content=_INSTRUCTIONS),
                    Message(role="user", content=question),
                ),
                response_format="json_object",
                max_output_tokens=96,
            )
        messages = (Message(role="user", content=DISPATCH_QUESTION),)
        query = _read_tool("query_pending", QUERY_DESCRIPTION)
        if self.template == "DISPATCH_QUERY" and self.argument is None:
            return CompletionRequest(
                binding=self.binding,
                messages=messages,
                tools=(query,),
                tool_choice="required",
                max_output_tokens=STAFF_TOOL_OUTPUT_TOKENS,
            )
        if self.template == "DISPATCH_NEXT" and type(self.argument) is bool:
            observation = (
                '{"hasPendingAssignment":true}'
                if self.argument
                else '{"hasPendingAssignment":false}'
            )
            return CompletionRequest(
                binding=self.binding,
                messages=(
                    *messages,
                    Message(
                        role="assistant",
                        tool_calls=(
                            ToolCall(id="pending_check", name="query_pending", arguments={}),
                        ),
                    ),
                    Message(role="tool", tool_call_id="pending_check", content=observation),
                ),
                tools=(query, _read_tool("list_candidates", CANDIDATES_DESCRIPTION)),
                tool_choice="auto",
                max_output_tokens=STAFF_TOOL_OUTPUT_TOKENS,
            )
        raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Unregistered staff projection")
