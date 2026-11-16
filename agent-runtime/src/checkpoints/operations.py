"""Read scoped operations data from durable Run metadata rows."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime

import psycopg
from psycopg.rows import class_row

_TIMESTAMP_PATTERN = (
    r"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}"
    r"([.][0-9]{1,6})?(Z|[+-][0-9]{2}:[0-9]{2})$"
)

_OPERATIONS_QUERY = """
WITH clock AS (
    SELECT statement_timestamp() AS observed_at,
           (statement_timestamp() AT TIME ZONE 'Asia/Shanghai')::date AS today
),
scoped AS MATERIALIZED (
    SELECT metadata -> 'run_metadata' AS run
    FROM checkpoints
    WHERE checkpoint_ns = '' AND checkpoint_id = thread_id
      AND metadata ? 'run_metadata'
      AND metadata -> 'run_metadata' ->> 'tenant_id' = %(tenant_id)s
      AND metadata -> 'run_metadata' ->> 'community_id' = %(community_id)s
      AND metadata -> 'run_metadata' ->> 'agent_type' = ANY(%(agent_types)s)
),
runs AS MATERIALIZED (
    SELECT run ->> 'status' AS status,
           CASE WHEN run ->> 'created_at' ~ %(timestamp_pattern)s
                THEN (run ->> 'created_at')::timestamptz END AS created_at,
           CASE WHEN run ->> 'updated_at' ~ %(timestamp_pattern)s
                THEN (run ->> 'updated_at')::timestamptz END AS updated_at
    FROM scoped
),
daily AS (
    SELECT (created_at AT TIME ZONE 'Asia/Shanghai')::date AS day, count(*) AS total
    FROM runs CROSS JOIN clock
    WHERE created_at >= ((today - 6)::timestamp AT TIME ZONE 'Asia/Shanghai')
      AND created_at <= observed_at
    GROUP BY 1
)
SELECT observed_at, today,
       ARRAY(
           SELECT coalesce(daily.total, 0)
           FROM generate_series(6, 0, -1) AS days(days_before_today)
           LEFT JOIN daily ON daily.day = clock.today - days.days_before_today
           ORDER BY days.days_before_today DESC
       ) AS daily_counts,
       totals.*
FROM clock
CROSS JOIN LATERAL (
    SELECT count(*) FILTER (WHERE status = 'QUEUED') AS queued,
           count(*) FILTER (WHERE status = 'RUNNING') AS running,
           count(*) FILTER (WHERE status = 'WAITING_APPROVAL') AS waiting_approval,
           count(*) FILTER (WHERE status = 'WAITING_HUMAN') AS waiting_human,
           count(*) FILTER (
               WHERE status = 'FAILED'
                 AND updated_at BETWEEN
                     observed_at - make_interval(mins => %(failure_window_minutes)s)
                     AND observed_at
           ) AS recent_failures,
           count(*) FILTER (
               WHERE status = 'RUNNING'
                 AND updated_at <= observed_at - make_interval(secs => %(running_age_seconds)s)
           ) AS long_running,
           count(*) FILTER (
               WHERE status IS NULL OR status <> ALL(%(known_states)s)
                  OR created_at IS NULL OR updated_at IS NULL
           ) AS invalid_records
    FROM runs
) AS totals
"""

_RUN_STATUS_QUERY = """
SELECT metadata -> 'run_metadata' ->> 'status' AS status,
       CASE WHEN metadata -> 'run_metadata' ->> 'created_at' ~ %(timestamp_pattern)s
            THEN (metadata -> 'run_metadata' ->> 'created_at')::timestamptz END AS created_at,
       CASE WHEN metadata -> 'run_metadata' ->> 'updated_at' ~ %(timestamp_pattern)s
            THEN (metadata -> 'run_metadata' ->> 'updated_at')::timestamptz END AS updated_at,
       statement_timestamp() AS observed_at
FROM checkpoints
WHERE thread_id = %(run_id)s AND checkpoint_id = %(run_id)s AND checkpoint_ns = ''
  AND metadata -> 'run_metadata' ->> 'agent_run_id' = %(run_id)s
  AND metadata -> 'run_metadata' ->> 'tenant_id' = %(tenant_id)s
  AND metadata -> 'run_metadata' ->> 'community_id' = %(community_id)s
  AND metadata -> 'run_metadata' ->> 'agent_type' = %(agent_type)s
"""


@dataclass(frozen=True)
class RuntimeRunStatusRow:
    status: str | None
    created_at: datetime | None
    updated_at: datetime | None
    observed_at: datetime


@dataclass(frozen=True)
class RuntimeOperationsCounts:
    observed_at: datetime
    today: date
    daily_counts: list[int]
    queued: int
    running: int
    waiting_approval: int
    waiting_human: int
    recent_failures: int
    long_running: int
    invalid_records: int


def read_operations_counts(
    connection_string: str,
    *,
    tenant_id: str,
    community_id: str,
    agent_types: list[str],
    known_states: list[str],
    failure_window_minutes: int,
    running_age_seconds: int,
) -> RuntimeOperationsCounts:
    """Use an independent, bounded read-only connection and one SQL snapshot."""
    with psycopg.connect(
        connection_string, row_factory=class_row(RuntimeOperationsCounts)
    ) as connection:
        connection.read_only = True
        row = connection.execute(
            _OPERATIONS_QUERY,
            {
                "tenant_id": tenant_id,
                "community_id": community_id,
                "agent_types": agent_types,
                "known_states": known_states,
                "timestamp_pattern": _TIMESTAMP_PATTERN,
                "failure_window_minutes": failure_window_minutes,
                "running_age_seconds": running_age_seconds,
            },
        ).fetchone()
        if row is None or row.invalid_records or len(row.daily_counts) != 7:
            raise ValueError("Invalid Runtime operations metadata")
        return row


def read_run_status(
    connection_string: str,
    *,
    run_id: str,
    tenant_id: str,
    community_id: str,
    agent_type: str,
) -> RuntimeRunStatusRow | None:
    """Use the exact durable Run checkpoint without loading its graph state."""
    with psycopg.connect(
        connection_string, row_factory=class_row(RuntimeRunStatusRow)
    ) as connection:
        connection.read_only = True
        return connection.execute(
            _RUN_STATUS_QUERY,
            {
                "run_id": run_id,
                "tenant_id": tenant_id,
                "community_id": community_id,
                "agent_type": agent_type,
                "timestamp_pattern": _TIMESTAMP_PATTERN,
            },
        ).fetchone()
