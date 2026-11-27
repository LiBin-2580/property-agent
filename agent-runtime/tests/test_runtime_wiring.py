"""Production runtime wiring invariants."""

import pytest

from checkpoints.bootstrap import initialize
from checkpoints.config import CheckpointConfig
from checkpoints.saver import CheckpointManager
from tool_client.registry import ToolRegistry


def test_core_tools_target_the_java_agent_tool_controller() -> None:
    registry = ToolRegistry()

    for name in (
        "query-context", "wiki-index", "wiki-read-pages", "reply-message", "create-work-item",
    ):
        spec = registry.get(name)
        assert spec is not None
        assert spec.endpoint.startswith("/internal/agent-tools/")
    assert registry.get("knowledge-search") is None


def test_checkpoint_manager_retains_and_closes_connection_context(monkeypatch) -> None:
    events: list[str] = []

    class FakeSaver:
        def setup(self) -> None:
            events.append("setup")

    class FakeContext:
        def __enter__(self) -> FakeSaver:
            events.append("enter")
            return FakeSaver()

        def __exit__(self, *_args: object) -> None:
            events.append("exit")

    monkeypatch.setattr(
        "checkpoints.saver.PostgresSaver.from_conn_string",
        lambda _dsn, pipeline=False: FakeContext(),
    )
    monkeypatch.setattr(CheckpointManager, "_verify_storage", lambda self: None)
    manager = CheckpointManager(CheckpointConfig(dsn="postgresql://agent_role:pw@localhost/agent_runtime"))

    manager.setup()
    assert manager.get_saver() is not None
    manager.close()

    assert events == ["enter", "exit"]  # Runtime must never execute DDL


def test_agent_role_requires_no_migration_credential() -> None:
    config = CheckpointConfig(
        dsn="postgresql://agent_role:pw@localhost/agent_runtime",
    )

    config.validate()


@pytest.mark.parametrize("dsn", [
    "postgresql://migration_role:fake@localhost/agent_runtime",
    "postgresql://postgres:fake@localhost/agent_runtime",
    "postgresql://agent_role:fake@localhost/property_app",
    "postgresql://agent_role:fake@localhost/%70roperty_app",
])
def test_rejects_privileged_or_business_database(dsn):
    with pytest.raises(ValueError):
        CheckpointConfig(dsn=dsn).validate()


def test_initializer_failure_exits_nonzero_without_credentials():
    import os
    import subprocess
    import sys
    environment = os.environ.copy()
    environment["AGENT_RUNTIME_MIGRATION_DATABASE_URL"] = (
        "postgresql://migration_role:private-marker@127.0.0.1:1/agent_runtime"
    )
    result = subprocess.run(
        [sys.executable, "-m", "checkpoints.bootstrap"], cwd="src",
        env=environment, capture_output=True, text=True, timeout=15,
    )
    assert result.returncode != 0
    assert "private-marker" not in result.stdout + result.stderr
    assert "initialization failed" in result.stderr


def test_independent_initializer_closes_migration_connections(
    monkeypatch,
) -> None:
    events: list[str] = []

    class FakeSaver:
        def __init__(self, label: str) -> None:
            self.label = label

        def setup(self) -> None:
            events.append(f"{self.label}:setup")

    class FakeContext:
        def __init__(self, label: str) -> None:
            self.label = label

        def __enter__(self) -> FakeSaver:
            events.append(f"{self.label}:enter")
            return FakeSaver(self.label)

        def __exit__(self, *_args: object) -> None:
            events.append(f"{self.label}:exit")

    class FakeConnection:
        def __enter__(self) -> "FakeConnection":
            events.append("grant:enter")
            return self

        def __exit__(self, *_args: object) -> None:
            events.append("grant:exit")

        def execute(self, _statement: object) -> None:
            events.append("grant:execute")

    monkeypatch.setattr(
        "checkpoints.bootstrap.PostgresSaver.from_conn_string",
        lambda dsn, pipeline=False: FakeContext("migration" if "migration" in dsn else "runtime"),
    )
    monkeypatch.setattr(
        "checkpoints.bootstrap.psycopg.connect",
        lambda _dsn: FakeConnection(),
    )
    initialize("postgresql://migration_role:pw@localhost/agent_runtime")
    assert events[:3] == ["migration:enter", "migration:setup", "migration:exit"]
    assert events.count("grant:execute") == 8
    assert events[-1] == "grant:exit"
    assert "runtime:enter" not in events
