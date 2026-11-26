"""Run one signed, fixed-content staff gateway diagnostic without exposing business data."""

from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, StrictBool, model_validator

from model_gateway.catalog import STAFF_TOOL_OUTPUT_TOKENS
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import (
    ModelBinding,
    ModelId,
    Revision,
)
from model_gateway.deployment import DeploymentFingerprint, require_profile
from model_gateway.gateway import ModelGateway
from model_gateway.staff_templates import ApprovedCompletion
from runtime.staff_model_error import model_failure_response
from runtime.staff_query_loop import LoopUnavailable, checked_profile, unavailable
from service_auth.verifier import VerifiedServiceRequest

router = APIRouter(prefix="/internal/runtime/staff-assistant", tags=["runtime"])


class _RunBinding(BaseModel):
    model_config = ConfigDict(extra="forbid")
    runId: UUID
    modelId: ModelId
    modelConfigRevision: Revision


class ModelCheck(_RunBinding):
    purpose: Literal["MODEL_CHECK", "CANDIDATE_CHECK"] = "MODEL_CHECK"
    captureDeployment: StrictBool = False
    expectedDeploymentFingerprint: DeploymentFingerprint | None = None

    @model_validator(mode="after")
    def check_deployment_request(self) -> "ModelCheck":
        if "captureDeployment" in self.model_fields_set and (
            self.purpose != "CANDIDATE_CHECK" or not self.captureDeployment
        ):
            raise ValueError("only a candidate check may request a deployment receipt")
        if (
            "expectedDeploymentFingerprint" in self.model_fields_set
            and self.expectedDeploymentFingerprint is None
        ):
            raise ValueError("an expected fingerprint must be present")
        return self


class ModelCheckReceipt(_RunBinding):
    status: Literal["SUCCEEDED"] = "SUCCEEDED"
    deploymentFingerprint: DeploymentFingerprint | None = None


class ProfileRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    modelId: ModelId
    purpose: Literal["DISPATCH_ADVICE", "QUERY_LOOP"] | None = None
    nativeTools: StrictBool = False

    @model_validator(mode="after")
    def explicit_purpose(self) -> "ProfileRequest":
        if "purpose" in self.model_fields_set and self.purpose is None:
            raise ValueError("a supplied profile purpose must be valid")
        if self.nativeTools and self.purpose != "QUERY_LOOP":
            raise ValueError("native tools require a query-loop profile")
        return self


class ProfileReceipt(BaseModel):
    modelId: ModelId
    deploymentFingerprint: DeploymentFingerprint


@router.post(
    "/deployment-profile",
    operation_id="getAssistantDeploymentProfile",
    response_model=ProfileReceipt,
)
async def deployment_profile(
    request: Request, body: ProfileRequest
) -> ProfileReceipt | JSONResponse:
    verified: VerifiedServiceRequest | None = getattr(
        request.state, "verified_service_request", None
    )
    if verified is None or verified.service_id != "java-api":
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    if body.purpose == "QUERY_LOOP":
        try:
            fingerprint = checked_profile(request.app, body.modelId, native_tools=body.nativeTools)
        except LoopUnavailable as exc:
            return unavailable(exc)
        return ProfileReceipt(modelId=body.modelId, deploymentFingerprint=fingerprint)
    if body.purpose == "DISPATCH_ADVICE" and (
        not request.app.state.staff_dispatch_advice_enabled
        or request.app.state.staff_dispatch_advice is None
        or not request.app.state.staff_service_auth_configured
    ):
        return JSONResponse({"code": "POLICY_DENIED"}, status_code=403)
    if body.purpose == "DISPATCH_ADVICE":
        gateway: ModelGateway | None = request.app.state.staff_gateway
        if gateway is None:
            return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)
        try:
            gateway.check_capabilities(
                body.modelId, tools=True, output_tokens=STAFF_TOOL_OUTPUT_TOKENS
            )
        except ModelGatewayError:
            return JSONResponse({"code": "POLICY_DENIED"}, status_code=403)
    fingerprint = require_profile(request.app.state.staff_deployments, body.modelId)
    return ProfileReceipt(modelId=body.modelId, deploymentFingerprint=fingerprint)


def probe_template(binding: ModelBinding, *, candidate: bool) -> ApprovedCompletion:
    return ApprovedCompletion(binding, "CANDIDATE_CHECK" if candidate else "MODEL_CHECK")


@router.post(
    "/model-check",
    operation_id="executeAssistantModelCheck",
    response_model=ModelCheckReceipt,
    response_model_exclude_none=True,
)
async def model_check(request: Request, body: ModelCheck) -> ModelCheckReceipt | JSONResponse:
    if request.headers.get("X-Service-Id") != "java-api":
        return JSONResponse({"code": "FORBIDDEN"}, status_code=403)
    gateway: ModelGateway | None = getattr(request.app.state, "staff_gateway", None)
    if gateway is None or not request.app.state.staff_service_auth_configured:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)
    fingerprint = None
    if body.captureDeployment or body.expectedDeploymentFingerprint is not None:
        fingerprint = require_profile(
            request.app.state.staff_deployments, body.modelId, body.expectedDeploymentFingerprint
        )
    binding = ModelBinding(model_id=body.modelId, config_revision=body.modelConfigRevision)
    candidate = body.purpose == "CANDIDATE_CHECK"
    try:
        result = await gateway.complete(
            probe_template(binding, candidate=candidate),
            agent_run_id=str(body.runId),
        )
    except ModelGatewayError as exc:
        return model_failure_response(exc)
    if candidate:
        valid = (
            result.finish_reason == "tool_calls"
            and not result.text
            and len(result.tool_calls) == 1
            and result.tool_calls[0].name == "verify_candidate"
            and not result.tool_calls[0].arguments
        )
    else:
        valid = result.finish_reason == "stop" and (result.text or "").strip() == "P017_OK"
    if not valid:
        return JSONResponse({"code": "INVALID_MODEL_OUTPUT"}, status_code=502)
    return ModelCheckReceipt(
        runId=body.runId,
        modelId=body.modelId,
        modelConfigRevision=body.modelConfigRevision,
        deploymentFingerprint=fingerprint if body.captureDeployment else None,
    )
