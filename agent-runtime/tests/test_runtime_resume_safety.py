"""未接入持久审批中断的 Runtime 恢复端点必须安全拒绝。"""

from __future__ import annotations

from copy import deepcopy
from unittest.mock import MagicMock

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pydantic import ValidationError

from checkpoints.saver import CheckpointManager
from runtime.models import AgentRunResumeRequest, AgentRunState
from runtime.routes import router
from runtime.service import RuntimeService, RuntimeServiceError

ACTION_TYPES = (
    "WORK_ORDER_ASSIGNMENT",
    "WORK_ORDER_PRIORITY_CHANGE",
    "COLLECTION_RESUME",
    "COLLECTION_LETTER_SEND",
)
RUN_ID = "00000000-0000-0000-0000-000000000001"
RESUME_BODY = {
    "approvedRequestId": "00000000-0000-0000-0000-000000000004",
    "actionType": "WORK_ORDER_ASSIGNMENT",
    "targetId": "00000000-0000-0000-0000-000000000005",
    "targetVersion": "private-target-version",
}


def run_metadata(status: AgentRunState) -> dict[str, str]:
    return {
        "agent_run_id": RUN_ID,
        "thread_id": RUN_ID,
        "agent_type": "WORK_ORDER",
        "tenant_id": "private-tenant-id",
        "community_id": "private-community-id",
        "status": status.value,
        "payload_hash": "private-payload-hash",
        "created_at": "2026-11-05T00:00:00+00:00",
        "updated_at": "2026-11-05T00:00:00+00:00",
    }


@pytest.mark.parametrize("action_type", ACTION_TYPES)
def test_resume_request_accepts_openapi_business_action_types(action_type: str) -> None:
    request = AgentRunResumeRequest.model_validate({**RESUME_BODY, "actionType": action_type})
    assert request.actionType.value == action_type


@pytest.mark.parametrize("decision", ["APPROVE", "REJECT", "RETURN"])
def test_resume_request_rejects_decisions_as_business_action_types(decision: str) -> None:
    with pytest.raises(ValidationError):
        AgentRunResumeRequest.model_validate({**RESUME_BODY, "actionType": decision})


@pytest.mark.asyncio
@pytest.mark.parametrize("status", list(AgentRunState))
@pytest.mark.parametrize("cache_miss", [False, True])
async def test_resume_without_durable_interrupt_preserves_every_run_state(
    status: AgentRunState,
    cache_miss: bool,
) -> None:
    metadata = run_metadata(status)
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = [] if cache_miss else [deepcopy(metadata)]
    manager.load_run_metadata.return_value = deepcopy(metadata)
    service = RuntimeService(manager)
    request = AgentRunResumeRequest.model_validate(RESUME_BODY)

    with pytest.raises(RuntimeServiceError) as error:
        await service.resume(RUN_ID, request)

    assert error.value.code == "STATE_CONFLICT"
    assert error.value.status_code == 409
    for sensitive in (*RESUME_BODY.values(), "private-tenant-id", "private-payload-hash"):
        assert sensitive not in error.value.message
    preserved = await service.get_run(RUN_ID)
    assert preserved.status == status
    assert preserved.updatedAt.isoformat() == metadata["updated_at"]
    assert service._tasks == {}
    manager.save_run_metadata.assert_not_called()
    assert manager.load_run_metadata.return_value == metadata


def test_resume_http_rejects_matching_claims_without_persisted_interrupt() -> None:
    metadata = run_metadata(AgentRunState.WAITING_APPROVAL)
    # 相同字段仅作为 metadata 中的声明，不能替代真实持久 interrupt。
    metadata.update({
        "pending_approval_request_id": RESUME_BODY["approvedRequestId"],
        "pending_action_type": RESUME_BODY["actionType"],
        "pending_target_id": RESUME_BODY["targetId"],
        "pending_target_version": RESUME_BODY["targetVersion"],
    })
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = [deepcopy(metadata)]
    manager.is_ready.return_value = True
    service = RuntimeService(manager)
    app = FastAPI()
    app.state.checkpoint_manager = manager
    app.state.runtime_service = service
    app.include_router(router)

    response = TestClient(app).post(f"/internal/runtime/runs/{RUN_ID}/resume", json=RESUME_BODY)

    assert response.status_code == 409
    assert response.json()["code"] == "STATE_CONFLICT"
    assert "private-" not in response.text
    assert service._tasks == {}
    assert service._runs[RUN_ID].status == AgentRunState.WAITING_APPROVAL
    manager.save_run_metadata.assert_not_called()


@pytest.mark.asyncio
async def test_resume_unknown_run_remains_not_found() -> None:
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = []
    manager.load_run_metadata.return_value = None
    service = RuntimeService(manager)

    with pytest.raises(RuntimeServiceError) as error:
        await service.resume(RUN_ID, AgentRunResumeRequest.model_validate(RESUME_BODY))

    assert error.value.code == "NOT_FOUND"
    assert error.value.status_code == 404
    assert service._tasks == {}
    manager.save_run_metadata.assert_not_called()
