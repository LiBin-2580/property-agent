"""Optional isolated PostgreSQL verification for the actual snapshot SQL."""

from __future__ import annotations

import os
from collections import Counter
from collections.abc import Iterator
from datetime import datetime, time, timedelta
from uuid import uuid4
from zoneinfo import ZoneInfo

import psycopg
import pytest
from psycopg import sql
from psycopg.conninfo import make_conninfo
from psycopg.types.json import Jsonb

from checkpoints.operations import RuntimeOperationsCounts, read_operations_counts, read_run_status
from runtime.models import AgentRunState

TENANT = "00000000-0000-4000-8000-000000000010"
COMMUNITY = "00000000-0000-4000-8000-000000000020"
OTHER_TENANT = "00000000-0000-4000-8000-000000000011"
OTHER_COMMUNITY = "00000000-0000-4000-8000-000000000021"
SHANGHAI = ZoneInfo("Asia/Shanghai")


@pytest.fixture()
def snapshot_database() -> Iterator[str]:
    dsn = os.getenv("PROPERTY_AGENT_RUNTIME_TEST_DSN")
    if dsn is None:
        pytest.skip("Requires an isolated PostgreSQL test connection")
    schema = sql.Identifier("test_runtime_ops_" + uuid4().hex)
    with psycopg.connect(dsn, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE SCHEMA {}").format(schema))
        try:
            admin.execute(
                sql.SQL("""
                    CREATE TABLE {}.checkpoints (
                        thread_id text NOT NULL,
                        checkpoint_ns text NOT NULL,
                        checkpoint_id text NOT NULL,
                        metadata jsonb NOT NULL,
                        PRIMARY KEY (thread_id, checkpoint_ns, checkpoint_id)
                    )
                """).format(schema)
            )
            yield make_conninfo(dsn, options=f"-c search_path={schema.as_string(admin)}")
        finally:
            admin.execute(sql.SQL("DROP TABLE IF EXISTS {}.checkpoints").format(schema))
            admin.execute(sql.SQL("DROP SCHEMA {}").format(schema))


def _snapshot(dsn: str) -> RuntimeOperationsCounts:
    return read_operations_counts(
        dsn,
        tenant_id=TENANT,
        community_id=COMMUNITY,
        agent_types=["COLLECTION", "CUSTOMER_SERVICE"],
        known_states=[state.value for state in AgentRunState],
        failure_window_minutes=15,
        running_age_seconds=60,
    )


def _insert(
    connection: psycopg.Connection,
    status: str,
    created_at: datetime,
    updated_at: datetime,
    *,
    tenant_id: str = TENANT,
    community_id: str = COMMUNITY,
    agent_type: str = "COLLECTION",
    duplicate: bool = False,
    namespace: str = "",
) -> str:
    run_id = str(uuid4())
    connection.execute(
        """INSERT INTO checkpoints (thread_id, checkpoint_ns, checkpoint_id, metadata)
           VALUES (%s, %s, %s, %s)""",
        (
            run_id,
            namespace,
            str(uuid4()) if duplicate else run_id,
            Jsonb(
                {
                    "run_metadata": {
                        "agent_run_id": run_id,
                        "tenant_id": tenant_id,
                        "community_id": community_id,
                        "agent_type": agent_type,
                        "status": status,
                        "created_at": created_at.isoformat(),
                        "updated_at": updated_at.isoformat(),
                    },
                    "rawPayload": "private",
                }
            ),
        ),
    )
    return run_id


def _database_now(connection: psycopg.Connection) -> datetime:
    row = connection.execute("SELECT statement_timestamp()").fetchone()
    assert row is not None and isinstance(row[0], datetime)
    return row[0]


def test_snapshot_scopes_and_counts_canonical_checkpoint_rows(snapshot_database) -> None:
    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        now = _database_now(connection)
        midnight = datetime.combine(now.astimezone(SHANGHAI).date(), time(), SHANGHAI)
        rows = [
            ("QUEUED", midnight, now),
            ("RUNNING", now - timedelta(hours=3), now - timedelta(minutes=2)),
            ("RUNNING", now - timedelta(minutes=5), now - timedelta(seconds=5)),
            ("WAITING_APPROVAL", now - timedelta(days=9), now - timedelta(days=8)),
            ("WAITING_HUMAN", midnight - timedelta(microseconds=1), now),
            ("FAILED", now - timedelta(hours=2), now - timedelta(minutes=10)),
            ("FAILED", now - timedelta(days=1), now - timedelta(minutes=16)),
            ("CANCELLED", now - timedelta(days=10), now - timedelta(days=10)),
        ]
        row_ids = [
            _insert(connection, status, created_at, updated_at)
            for status, created_at, updated_at in rows
        ]
        _insert(connection, "QUEUED", now, now, agent_type="CUSTOMER_SERVICE")
        _insert(connection, "FAILED", now, now, tenant_id=OTHER_TENANT)
        _insert(connection, "FAILED", now, now, community_id=OTHER_COMMUNITY)
        _insert(connection, "FAILED", now, now, agent_type="WORK_ORDER")
        _insert(connection, "FAILED", now, now, agent_type="ORCHESTRATOR")
        _insert(connection, "FAILED", now, now, duplicate=True)
        _insert(connection, "FAILED", now, now, namespace="another-graph")

    snapshot = _snapshot(snapshot_database)
    assert snapshot.today == snapshot.observed_at.astimezone(SHANGHAI).date()
    assert snapshot.queued == snapshot.running == 2
    assert snapshot.waiting_approval == snapshot.waiting_human == 1
    created = Counter(created_at.astimezone(SHANGHAI).date() for _, created_at, _ in rows)
    created[now.astimezone(SHANGHAI).date()] += 1
    assert snapshot.daily_counts == [
        created[snapshot.today - timedelta(days=offset)] for offset in range(6, -1, -1)
    ]
    assert snapshot.recent_failures == 1
    assert snapshot.long_running == 1

    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        connection.execute(
            """UPDATE checkpoints
               SET metadata = jsonb_set(metadata, '{run_metadata,status}', '"SUCCEEDED"')
               WHERE thread_id = %s AND checkpoint_id = thread_id""",
            (row_ids[5],),
        )
    assert _snapshot(snapshot_database).recent_failures == 0


def test_snapshot_empty_and_invalid_scoped_metadata(snapshot_database) -> None:
    empty = _snapshot(snapshot_database)
    assert empty.daily_counts == [0] * 7
    assert empty.queued == empty.running == empty.recent_failures == empty.long_running == 0
    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        now = _database_now(connection)
        _insert(connection, "UNKNOWN", now, now, community_id=OTHER_COMMUNITY)
        assert _snapshot(snapshot_database).invalid_records == 0
        _insert(connection, "UNKNOWN", now, now)
    with pytest.raises(ValueError, match="Invalid Runtime operations metadata"):
        _snapshot(snapshot_database)


def test_run_status_queries_one_canonical_checkpoint_in_exact_scope(snapshot_database) -> None:
    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        now = _database_now(connection)
        created_at = now - timedelta(minutes=1)
        run_id = _insert(connection, "QUEUED", created_at, now, agent_type="ORCHESTRATOR")
        other_namespace = _insert(connection, "QUEUED", now, now, namespace="other")
        other_checkpoint = _insert(connection, "QUEUED", now, now, duplicate=True)
    scope = {
        "tenant_id": TENANT,
        "community_id": COMMUNITY,
        "agent_type": "ORCHESTRATOR",
    }
    initial = read_run_status(snapshot_database, run_id=run_id, **scope)
    assert initial is not None
    assert initial.status == "QUEUED"
    assert initial.created_at == created_at
    assert initial.updated_at == now
    assert initial.observed_at >= now
    for mismatch in (
        {"tenant_id": OTHER_TENANT},
        {"community_id": OTHER_COMMUNITY},
        {"agent_type": "COLLECTION"},
    ):
        assert read_run_status(snapshot_database, run_id=run_id, **(scope | mismatch)) is None
    for noncanonical in (other_namespace, other_checkpoint):
        assert read_run_status(
            snapshot_database, run_id=noncanonical, **(scope | {"agent_type": "COLLECTION"})
        ) is None

    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        connection.execute(
            """UPDATE checkpoints
               SET metadata = jsonb_set(metadata, '{run_metadata,status}', '"SUCCEEDED"')
               WHERE thread_id = %s AND checkpoint_id = thread_id""",
            (run_id,),
        )
    latest = read_run_status(snapshot_database, run_id=run_id, **scope)
    assert latest is not None and latest.status == "SUCCEEDED"
    assert latest.observed_at >= initial.observed_at

    with psycopg.connect(snapshot_database, autocommit=True) as connection:
        connection.execute(
            """UPDATE checkpoints
                  SET metadata = jsonb_set(
                      metadata, '{run_metadata,agent_run_id}', to_jsonb(%s::text)
                  )
                WHERE thread_id = %s AND checkpoint_id = thread_id""",
            (str(uuid4()), run_id),
        )
    assert read_run_status(snapshot_database, run_id=run_id, **scope) is None
