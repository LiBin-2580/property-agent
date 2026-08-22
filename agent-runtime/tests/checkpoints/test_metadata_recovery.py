"""Checkpoint metadata 重启恢复测试。

P006-M4-4b 前置：验证 Run metadata 持久化和重启恢复能力。
"""

from __future__ import annotations

import hashlib
import json
import uuid
from datetime import UTC, datetime
from unittest.mock import MagicMock

import pytest

from checkpoints.runtime_state import RunMetadata
from checkpoints.saver import CheckpointManager
from runtime.models import AgentRunCreateRequest, AgentRunState, AgentType
from runtime.service import RuntimeService, RuntimeServiceError


@pytest.fixture
def mock_checkpoint_manager() -> MagicMock:
    """创建 mock CheckpointManager。"""
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = []
    manager.load_run_metadata.return_value = None
    return manager


@pytest.fixture
def sample_request() -> AgentRunCreateRequest:
    """创建示例请求。"""
    return AgentRunCreateRequest(
        agentRunId=str(uuid.uuid4()),
        agentType=AgentType.CUSTOMER_SERVICE,
        tenantId=str(uuid.uuid4()),
        communityId=str(uuid.uuid4()),
        payloadVersion="v1",
        payload={"message": "test"},
    )


@pytest.mark.asyncio
async def test_submit_saves_metadata(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """submit() 首次提交应将 Run metadata 写入 Checkpoint metadata。"""
    service = RuntimeService(mock_checkpoint_manager)

    await service.submit(
        sample_request,
        idempotency_key="test-key-1",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 验证 save_run_metadata 被调用
    mock_checkpoint_manager.save_run_metadata.assert_called_once()
    call_args = mock_checkpoint_manager.save_run_metadata.call_args
    assert call_args[0][0] == sample_request.agentRunId  # agent_run_id


@pytest.mark.asyncio
async def test_submit_idempotent_same_payload(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """重复 agent_run_id 同 payload 应返回同一 Run（幂等）。"""
    service = RuntimeService(mock_checkpoint_manager)

    # 第一次提交
    response1 = await service.submit(
        sample_request,
        idempotency_key="test-key-1",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 第二次提交（相同 payload）
    response2 = await service.submit(
        sample_request,
        idempotency_key="test-key-2",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 验证返回同一 Run
    assert response1.agentRunId == response2.agentRunId
    assert response1.id == response2.id


@pytest.mark.asyncio
async def test_submit_conflict_different_payload(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """同 agent_run_id 异 payload 应返回 409 IDEMPOTENCY_CONFLICT。"""
    service = RuntimeService(mock_checkpoint_manager)

    # 第一次提交
    await service.submit(
        sample_request,
        idempotency_key="test-key-1",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 第二次提交（不同 payload）
    different_request = AgentRunCreateRequest(
        agentRunId=sample_request.agentRunId,  # 相同 ID
        agentType=AgentType.CUSTOMER_SERVICE,
        tenantId=sample_request.tenantId,
        communityId=sample_request.communityId,
        payloadVersion="v1",
        payload={"message": "different"},  # 不同 payload
    )

    with pytest.raises(RuntimeServiceError) as exc_info:
        await service.submit(
            different_request,
            idempotency_key="test-key-2",
            agent_run_id_header=sample_request.agentRunId,
        )

    assert exc_info.value.code == "IDEMPOTENCY_CONFLICT"
    assert exc_info.value.status_code == 409


@pytest.mark.asyncio
async def test_submit_idempotent_from_checkpoint(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """缓存 miss 时应从 Checkpoint 读取并返回同一 Run。"""
    # 模拟 Checkpoint 中有 metadata
    stored_metadata: RunMetadata = {
        "agent_run_id": sample_request.agentRunId,
        "agent_type": "CUSTOMER_SERVICE",
        "tenant_id": sample_request.tenantId,
        "community_id": sample_request.communityId,
        "status": "QUEUED",
        "payload_hash": "test-hash",
        "thread_id": sample_request.agentRunId,
        "created_at": datetime.now(UTC).isoformat(),
        "updated_at": datetime.now(UTC).isoformat(),
    }
    mock_checkpoint_manager.load_run_metadata.return_value = stored_metadata

    # 计算正确的 payload hash
    content = json.dumps(
        sample_request.model_dump(), sort_keys=True, ensure_ascii=False
    ).encode("utf-8")
    correct_hash = hashlib.sha256(content).hexdigest()
    stored_metadata["payload_hash"] = correct_hash

    service = RuntimeService(mock_checkpoint_manager)

    # 提交（缓存 miss，从 Checkpoint 读取）
    response = await service.submit(
        sample_request,
        idempotency_key="test-key-1",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 验证返回正确的 Run
    assert response.agentRunId == sample_request.agentRunId


@pytest.mark.asyncio
async def test_get_run_from_cache(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """get_run() 应优先从缓存读取。"""
    service = RuntimeService(mock_checkpoint_manager)

    # 先提交
    await service.submit(
        sample_request,
        idempotency_key="test-key-1",
        agent_run_id_header=sample_request.agentRunId,
    )

    # 从缓存读取
    response = await service.get_run(sample_request.agentRunId)
    assert response.agentRunId == sample_request.agentRunId


@pytest.mark.asyncio
async def test_get_run_from_checkpoint(
    mock_checkpoint_manager: MagicMock,
    sample_request: AgentRunCreateRequest,
) -> None:
    """缓存 miss 时应从 Checkpoint 读取。"""
    # 模拟 Checkpoint 中有 metadata
    stored_metadata: RunMetadata = {
        "agent_run_id": sample_request.agentRunId,
        "agent_type": "CUSTOMER_SERVICE",
        "tenant_id": sample_request.tenantId,
        "community_id": sample_request.communityId,
        "status": "QUEUED",
        "payload_hash": "test-hash",
        "thread_id": sample_request.agentRunId,
        "created_at": datetime.now(UTC).isoformat(),
        "updated_at": datetime.now(UTC).isoformat(),
    }
    mock_checkpoint_manager.load_run_metadata.return_value = stored_metadata

    service = RuntimeService(mock_checkpoint_manager)

    # 从 Checkpoint 读取
    response = await service.get_run(sample_request.agentRunId)
    assert response.agentRunId == sample_request.agentRunId


@pytest.mark.asyncio
async def test_get_run_not_found(
    mock_checkpoint_manager: MagicMock,
) -> None:
    """不存在的 Run 应返回 404。"""
    service = RuntimeService(mock_checkpoint_manager)

    with pytest.raises(RuntimeServiceError) as exc_info:
        await service.get_run("non-existent-run-id")

    assert exc_info.value.code == "NOT_FOUND"
    assert exc_info.value.status_code == 404


@pytest.mark.asyncio
async def test_rebuild_cache_from_checkpoint(
    mock_checkpoint_manager: MagicMock,
) -> None:
    """进程重启后应从 Checkpoint 重建缓存。"""
    # 模拟 Checkpoint 中有多个 Run metadata
    run_id_1 = str(uuid.uuid4())
    run_id_2 = str(uuid.uuid4())

    metadata_1: RunMetadata = {
        "agent_run_id": run_id_1,
        "agent_type": "CUSTOMER_SERVICE",
        "tenant_id": str(uuid.uuid4()),
        "community_id": str(uuid.uuid4()),
        "status": "QUEUED",
        "payload_hash": "hash-1",
        "thread_id": run_id_1,
        "created_at": datetime.now(UTC).isoformat(),
        "updated_at": datetime.now(UTC).isoformat(),
    }

    metadata_2: RunMetadata = {
        "agent_run_id": run_id_2,
        "agent_type": "WORK_ORDER",
        "tenant_id": str(uuid.uuid4()),
        "community_id": str(uuid.uuid4()),
        "status": "RUNNING",
        "payload_hash": "hash-2",
        "thread_id": run_id_2,
        "created_at": datetime.now(UTC).isoformat(),
        "updated_at": datetime.now(UTC).isoformat(),
    }

    mock_checkpoint_manager.list_run_metadata.return_value = [metadata_1, metadata_2]

    # 创建新实例（模拟重启）
    service = RuntimeService(mock_checkpoint_manager)

    # 验证缓存已重建
    assert run_id_1 in service._runs
    assert run_id_2 in service._runs
    assert service._runs[run_id_1].status == AgentRunState.QUEUED
    assert service._runs[run_id_2].status == AgentRunState.RUNNING


@pytest.mark.asyncio
async def test_rebuild_cache_empty_checkpoint(
    mock_checkpoint_manager: MagicMock,
) -> None:
    """Checkpoint 为空时缓存应初始化为空 dict。"""
    mock_checkpoint_manager.list_run_metadata.return_value = []

    service = RuntimeService(mock_checkpoint_manager)

    assert len(service._runs) == 0
