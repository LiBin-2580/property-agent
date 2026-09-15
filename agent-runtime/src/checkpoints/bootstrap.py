"""Run separately before the server: python -m checkpoints.bootstrap.

Only this short-lived command receives AGENT_RUNTIME_MIGRATION_DATABASE_URL.
It never imports main or loads the shared project .env.
"""

import os

import psycopg
from langgraph.checkpoint.postgres import PostgresSaver
from psycopg import sql
from psycopg.conninfo import conninfo_to_dict, make_conninfo


def initialize(dsn: str) -> None:
    params = conninfo_to_dict(dsn)
    if params.get("dbname") != "agent_runtime" or params.get("user") != "migration_role":
        raise ValueError("Initializer requires migration_role on agent_runtime")
    dsn = make_conninfo(dsn, connect_timeout=3, options="-c statement_timeout=30000")
    with PostgresSaver.from_conn_string(dsn, pipeline=False) as saver:
        saver.setup()
    with psycopg.connect(dsn) as connection:
        connection.execute("REVOKE CONNECT ON DATABASE agent_runtime FROM PUBLIC")
        connection.execute("GRANT CONNECT ON DATABASE agent_runtime TO agent_role")
        connection.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC, agent_role")
        connection.execute("GRANT USAGE ON SCHEMA public TO agent_role")
        for table in ("checkpoints", "checkpoint_blobs", "checkpoint_writes"):
            connection.execute(
                sql.SQL("GRANT SELECT, INSERT, UPDATE, DELETE ON {} TO agent_role")
                .format(sql.Identifier(table))
            )
        connection.execute("GRANT SELECT ON checkpoint_migrations TO agent_role")


if __name__ == "__main__":
    try:
        initialize(os.environ["AGENT_RUNTIME_MIGRATION_DATABASE_URL"])
    except Exception:
        # Connection exceptions can embed credentials; do not print raw exceptions.
        raise SystemExit(
            "Checkpoint initialization failed; check database and migration configuration"
        ) from None
    print("Checkpoint initialization complete")
