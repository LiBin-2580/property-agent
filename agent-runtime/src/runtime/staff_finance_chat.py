"""Retired T03 normalization endpoint, retained for reference and not mounted in T04."""

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field

from agents.staffassistant.finance_intent import FinanceIntent, interpret

router = APIRouter(prefix="/internal/runtime/staff-assistant", tags=["runtime"])


class FinanceQuestion(BaseModel):
    model_config = ConfigDict(extra="forbid")
    question: str = Field(min_length=1, max_length=300)


@router.post(
    "/finance-intent",
    operation_id="interpretStaffFinanceChat",
    response_model=FinanceIntent,
    response_model_exclude_none=True,
)
async def finance_intent(request: Request, body: FinanceQuestion) -> FinanceIntent | JSONResponse:
    if (
        request.headers.get("X-Service-Id") != "java-api"
        or not request.app.state.staff_service_auth_configured
    ):
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    return interpret(body.question)
