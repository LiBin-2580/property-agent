"""Production runtime wiring invariants."""

import pytest

from checkpoints.config import CheckpointConfig
from checkpoints.saver import CheckpointManager
from tool_client.registry import ToolRegistry


def test_core_tools_target_the_java_agent_tool_controller() -> None:
    registry = ToolRegistry()

    for name in ("query-context", "knowledge-search", "reply-message", "create-work-item"):
        spec = registry.get(name)
        assert spec is not None
        assert spec.endpoint.startswith("/internal/agent-tools/")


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
    manager = CheckpointManager(CheckpointConfig(dsn="postgresql://localhost/agent_runtime"))

    manager.setup()
    assert manager.get_saver() is not None
    manager.close()

    assert events == ["enter", "setup", "exit"]


def test_agent_role_requires_a_separate_migration_connection() -> None:
    config = CheckpointConfig(
        dsn="postgresql://agent_role:pw@localhost/agent_runtime",
    )

    with pytest.raises(ValueError, match="Migration DSN"):
        config.validate()


def test_checkpoint_manager_bootstraps_with_migration_role_then_uses_runtime_role(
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
        "checkpoints.saver.PostgresSaver.from_conn_string",
        lambda dsn, pipeline=False: FakeContext("migration" if "migration" in dsn else "runtime"),
    )
    monkeypatch.setattr(
        "checkpoints.saver.psycopg.connect",
        lambda _dsn, autocommit=False: FakeConnection(),
    )
    manager = CheckpointManager(
        CheckpointConfig(
            dsn="postgresql://agent_role:pw@localhost/agent_runtime",
            migration_dsn="postgresql://migration_role:pw@localhost/agent_runtime",
        )
    )

    manager.setup()
    assert manager.get_saver() is not None
    manager.close()

    assert events[:3] == ["migration:enter", "migration:setup", "migration:exit"]
    assert events.count("grant:execute") == 6
    assert events[-2:] == ["runtime:enter", "runtime:exit"]
