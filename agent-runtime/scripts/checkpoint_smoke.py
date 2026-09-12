"""Isolated PostgreSQL smoke test. Uses cached image and tmpfs, never project volumes."""

import subprocess
import sys
import time
import uuid
from pathlib import Path

import psycopg
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from checkpoints.bootstrap import initialize  # noqa: E402
from checkpoints.config import CheckpointConfig  # noqa: E402
from checkpoints.saver import CheckpointManager  # noqa: E402


def docker(*args: str) -> str:
    result = subprocess.run(
        ["docker", *args], check=True, capture_output=True, text=True, timeout=60
    )
    return result.stdout.strip()


def smoke() -> None:
    name = "p010-checkpoint-smoke-" + uuid.uuid4().hex[:10]
    init_dir = Path(__file__).resolve().parents[2] / "infra/compose/pg-init"
    docker(
        "run", "--pull", "never", "--rm", "-d", "--name", name,
        "--tmpfs", "/var/lib/postgresql", "-p", "127.0.0.1::5432",
        "-e", "POSTGRES_PASSWORD=smoke-fixture-only",
        "-v", f"{init_dir}:/docker-entrypoint-initdb.d:ro", "postgres:18.4",
    )
    manager = None
    try:
        port = docker("port", name, "5432/tcp").split(":")[-1]
        migration = (
            f"postgresql://migration_role:mig_placeholder_2026@127.0.0.1:{port}/agent_runtime"
        )
        runtime = (
            f"postgresql://agent_role:agent_placeholder_2026@127.0.0.1:{port}/agent_runtime"
        )
        for attempt in range(30):
            try:
                with psycopg.connect(migration, connect_timeout=1):
                    break
            except psycopg.OperationalError:
                if attempt == 29:
                    raise
                time.sleep(1)
        manager = CheckpointManager(CheckpointConfig(dsn=runtime))
        try:
            manager.setup()
        except Exception:
            assert not manager.is_ready()
        else:
            raise AssertionError("empty schema must not report ready")
        initialize(migration)
        manager.setup()
        assert manager.is_ready()
        assert not hasattr(manager._config, "migration_dsn")
        run_id = str(uuid.uuid4())
        metadata = {
            "agent_run_id": run_id, "agent_type": "CUSTOMER_SERVICE",
            "status": "SUCCEEDED", "thread_id": run_id,
            "created_at": "2026-09-12T00:00:00+00:00",
        }
        manager.save_run_metadata(run_id, metadata)
        assert manager.load_run_metadata(run_id)["status"] == "SUCCEEDED"
        manager.close()
        initialize(migration)  # upgrade/setup replay must preserve the checkpoint
        manager = CheckpointManager(CheckpointConfig(dsn=runtime))
        manager.setup()
        assert manager.load_run_metadata(run_id)["status"] == "SUCCEEDED"
        with psycopg.connect(runtime) as conn:
            assert conn.execute(
                "SELECT has_schema_privilege(current_user,'public','CREATE')"
            ).fetchone() == (False,)
        try:
            with psycopg.connect(runtime.replace("/agent_runtime", "/property_app")):
                raise AssertionError("agent_role connected to business database")
        except psycopg.OperationalError:
            pass
        from main import create_app
        app = create_app()
        app.state.checkpoint_manager = manager
        client = TestClient(app)
        assert client.get("/healthz").status_code == 200
        # The DB stays healthy while only the actual Saver connection is terminated.
        backend_pid = manager.get_saver().conn.info.backend_pid
        with psycopg.connect(runtime, autocommit=True) as probe:
            assert probe.execute("SELECT pg_terminate_backend(%s)", (backend_pid,)).fetchone()[0]
        time.sleep(0.2)
        assert client.get("/healthz").status_code == 503
        assert client.get("/internal/runtime/runs").status_code == 503
        manager.close()
        manager = CheckpointManager(CheckpointConfig(dsn=runtime))
        manager.setup()
        app.state.checkpoint_manager = manager
        assert client.get("/healthz").status_code == 200
        assert manager.load_run_metadata(run_id)["status"] == "SUCCEEDED"
        # Exercise a genuine dependency outage, without stopping the user's database.
        docker("stop", name)
        assert client.get("/healthz").status_code == 503
        assert client.get("/internal/runtime/runs").status_code == 503
        print("PASS: bootstrap, DML, recovery, isolation, lost Saver connection 503, DB outage 503")
    finally:
        if manager is not None:
            manager.close()
        subprocess.run(["docker", "stop", name], capture_output=True, timeout=30)


if __name__ == "__main__":
    smoke()
