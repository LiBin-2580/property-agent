"""Runtime Checkpoint configuration: runtime credentials only (ADR-009)."""

from dataclasses import dataclass

from psycopg.conninfo import conninfo_to_dict, make_conninfo


@dataclass(frozen=True)
class CheckpointConfig:
    enabled: bool = True
    dsn: str = ""
    min_pool_size: int = 1
    max_pool_size: int = 5
    setup_timeout_seconds: float = 10.0

    def validate(self) -> None:
        if not self.enabled:
            return
        try:
            params = conninfo_to_dict(self.dsn)
        except Exception:
            raise ValueError("Invalid Checkpoint runtime DSN") from None
        if params.get("dbname") != "agent_runtime" or params.get("user") != "agent_role":
            raise ValueError("Runtime requires agent_role on agent_runtime")
        if params.get("service") or params.get("options"):
            raise ValueError("Runtime DSN cannot override service or session options")

    def connection_string(self) -> str:
        self.validate()
        return make_conninfo(
            self.dsn, connect_timeout=3, options="-c statement_timeout=3000",
        )
