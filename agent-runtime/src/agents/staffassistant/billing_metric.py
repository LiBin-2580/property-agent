"""T04: determine the basis of a receipts question. Only authored public examples can leave."""

import json
from dataclasses import dataclass
from enum import StrEnum

from pydantic import BaseModel, ConfigDict

from model_gateway.client import ModelGatewayError
from model_gateway.contracts import ModelBinding
from model_gateway.gateway import ModelGateway
from model_gateway.schemas import ErrorCategory
from model_gateway.staff_templates import PUBLIC_QUESTIONS as PUBLIC_QUESTIONS
from model_gateway.staff_templates import ApprovedCompletion


# No tenant data, amounts, object identifiers or free-text entry point.
class MetricBasis(StrEnum):
    BILL_PERIOD = "BILL_PERIOD"
    PAYMENT_DATE = "PAYMENT_DATE"
    CLARIFY = "CLARIFY"
    OUT_OF_SCOPE = "OUT_OF_SCOPE"


class _Decision(BaseModel):
    model_config = ConfigDict(extra="forbid")
    basis: MetricBasis


@dataclass(frozen=True)
class Classification:
    basis: MetricBasis
    prompt_tokens: int | None
    completion_tokens: int | None


async def classify_public_billing_question(
    gateway: ModelGateway,
    binding: ModelBinding,
    question_id: str,
) -> Classification:
    answer = await gateway.complete(
        ApprovedCompletion(binding, "BILLING_EXAMPLE", question_id),
        agent_run_id=f"billing-eval-{question_id}",
    )
    try:
        if answer.finish_reason != "stop" or not answer.text:
            raise ValueError
        pairs = json.loads(answer.text, object_pairs_hook=tuple)
        if not isinstance(pairs, tuple) or len(pairs) != 1 or pairs[0][0] != "basis":
            raise ValueError
        basis = _Decision.model_validate(dict(pairs)).basis
    except (ValueError, RecursionError):
        raise ModelGatewayError(
            ErrorCategory.INVALID_MODEL_OUTPUT, "Invalid billing basis"
        ) from None
    return Classification(basis, answer.usage.prompt_tokens, answer.usage.completion_tokens)
