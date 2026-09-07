"""Production runtime wiring invariants."""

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
