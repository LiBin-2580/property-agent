"""Signed phase decisions for a read-only staff assistant workflow."""

from uuid import UUID

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, StrictBool, model_validator

from agents.staffassistant.dispatch_advice import Action, DecisionState, Phase
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import ModelBinding, ModelId, Revision
from model_gateway.deployment import DeploymentFingerprint, require_profile
from runtime.staff_model_error import model_failure_response

router = APIRouter(prefix="/internal/runtime/staff-assistant/dispatch-advice", tags=["runtime"])


class DecisionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    runId: UUID
    modelId: ModelId
    modelConfigRevision: Revision
    expectedDeploymentFingerprint: DeploymentFingerprint | None = None
    phase: Phase
    hasPendingAssignment: StrictBool | None = None
    permittedAction: Action | None = None

    @model_validator(mode="after")
    def check_observation(self) -> "DecisionRequest":
        if (
            "expectedDeploymentFingerprint" in self.model_fields_set
            and self.expectedDeploymentFingerprint is None
        ):
            raise ValueError("an expected fingerprint must be present")
        if "permittedAction" in self.model_fields_set and (
            self.permittedAction is None
            or (self.phase == "CHECK_PENDING") != (self.permittedAction == "CHECK_PENDING")
        ):
            raise ValueError("invalid action grant for this phase")
        if self.phase == "CHECK_PENDING" and "hasPendingAssignment" in self.model_fields_set:
            raise ValueError("initial decision has no observation")
        if self.phase == "SELECT_NEXT" and self.hasPendingAssignment is None:
            raise ValueError("next decision requires a confirmed boolean")
        return self


class DecisionReceipt(BaseModel):
    runId: UUID
    modelId: ModelId
    modelConfigRevision: Revision
    action: Action


@router.post("/decision", operation_id="decideDispatchAdviceStep", response_model=DecisionReceipt)
async def decision(request: Request, body: DecisionRequest) -> DecisionReceipt | JSONResponse:
    if request.headers.get("X-Service-Id") != "java-api":
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    if not request.app.state.staff_dispatch_advice_enabled:
        return JSONResponse({"code": "POLICY_DENIED"}, status_code=403)
    graph = request.app.state.staff_dispatch_advice
    if graph is None or not request.app.state.staff_service_auth_configured:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)
    if body.expectedDeploymentFingerprint is not None:
        require_profile(
            request.app.state.staff_deployments, body.modelId, body.expectedDeploymentFingerprint
        )
    try:
        state: DecisionState = {
            "run_id": str(body.runId),
            "binding": ModelBinding(
                model_id=body.modelId, config_revision=body.modelConfigRevision
            ),
            "phase": body.phase,
            "has_pending": body.hasPendingAssignment,
        }
        if body.permittedAction is not None:
            state["permitted_action"] = body.permittedAction
        action = await graph(state)
    except ModelGatewayError as exc:
        return model_failure_response(exc)
    return DecisionReceipt(
        runId=body.runId,
        modelId=body.modelId,
        modelConfigRevision=body.modelConfigRevision,
        action=action,
    )
