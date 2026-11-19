"""env_loader 单元测试（IDE 运行支持）。"""

from __future__ import annotations

import os
from collections.abc import Iterator
from pathlib import Path
from unittest.mock import patch

import pytest

from env_loader import load_project_env


@pytest.fixture(autouse=True)
def isolate_process_environment() -> Iterator[None]:
    # load_project_env writes directly to os.environ (including keys absent at test start).
    with patch.dict(os.environ):
        yield


def test_runtime_does_not_load_or_retain_migration_credentials(tmp_path, monkeypatch):
    path = tmp_path / '.env'
    path.write_text('AGENT_RUNTIME_MIGRATION_DATABASE_URL=fake-secret\n'
                    'POSTGRES_MIGRATION_PASSWORD=fake-secret\n'
                    'MODEL_GATEWAY_MODEL=test-model\n', encoding='utf-8')
    monkeypatch.setenv('POSTGRES_MIGRATION_PASSWORD', 'inherited-secret')
    monkeypatch.delenv('AGENT_RUNTIME_MIGRATION_DATABASE_URL', raising=False)
    load_project_env(path)
    assert 'AGENT_RUNTIME_MIGRATION_DATABASE_URL' not in os.environ
    assert 'POSTGRES_MIGRATION_PASSWORD' not in os.environ


def test_load_project_env_missing_file_is_noop() -> None:
    """不存在的 .env 文件静默跳过，不抛异常。"""
    load_project_env(Path("nonexistent-env-file"))
    # 无断言：只验证不抛异常


def test_load_project_env_injects_missing_keys(tmp_path: Path, monkeypatch) -> None:
    """缺失的键从 .env 注入 os.environ。"""
    env_file = tmp_path / ".env"
    env_file.write_text(
        "AGENT_RUNTIME_DATABASE_URL=postgresql://agent_role:pw@127.0.0.1:5432/agent_runtime\n"
        "MODEL_GATEWAY_BASE_URL=https://api.deepseek.com/v1\n"
        "DEEPSEEK_API_KEY=test-deepseek-env-file\n"
        "# 注释行应被忽略\n",
        encoding="utf-8",
    )
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    monkeypatch.delenv("MODEL_GATEWAY_BASE_URL", raising=False)
    monkeypatch.delenv("DEEPSEEK_API_KEY", raising=False)

    load_project_env(env_file)

    assert os.environ["AGENT_RUNTIME_DATABASE_URL"] == (
        "postgresql://agent_role:pw@127.0.0.1:5432/agent_runtime"
    )
    assert os.environ["MODEL_GATEWAY_BASE_URL"] == "https://api.deepseek.com/v1"
    assert os.environ["DEEPSEEK_API_KEY"] == "test-deepseek-env-file"


def test_load_project_env_does_not_override_existing(tmp_path: Path, monkeypatch) -> None:
    """已存在的环境变量优先，.env 不覆盖（脚本注入的配置保持生效）。"""
    env_file = tmp_path / ".env"
    env_file.write_text("AGENT_RUNTIME_DATABASE_URL=from-file\n", encoding="utf-8")
    monkeypatch.setenv("AGENT_RUNTIME_DATABASE_URL", "from-shell")

    load_project_env(env_file)

    assert os.environ["AGENT_RUNTIME_DATABASE_URL"] == "from-shell"


def test_load_project_env_handles_quotes_and_spaces(tmp_path: Path, monkeypatch) -> None:
    """值两侧的空格与引号被清理。"""
    env_file = tmp_path / ".env"
    env_file.write_text(
        'SERVICE_AUTH_KEY_ACTIVE = "dev-placeholder-key"  \n',
        encoding="utf-8",
    )
    monkeypatch.delenv("SERVICE_AUTH_KEY_ACTIVE", raising=False)

    load_project_env(env_file)

    assert os.environ["SERVICE_AUTH_KEY_ACTIVE"] == "dev-placeholder-key"
