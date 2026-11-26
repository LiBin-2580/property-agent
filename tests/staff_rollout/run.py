"""Compare cold and bounded-drain rollout with real Spring, PostgreSQL and two local Runtimes."""

import argparse
import hashlib
import http.client
import http.cookiejar
import http.server
import json
import os
import re
import secrets
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from datetime import UTC, datetime
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tests/dispatch_benchmark"))
from run import boot, docker, free_port, serve

BASE = "/api/v1/staff-assistant"
MODEL = "deepseek-flash"
TENANT = "11111111-1111-1111-1111-111111111111"
COMMUNITY = "22222222-2222-2222-2222-222222222222"


class Provider(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        try:
            label, *tail = self.path.strip("/").split("/")
            assert label in ("A", "B") and tail == ["chat", "completions"]
            wire = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            assert wire["model"] == MODEL
            assert not any(
                marker in json.dumps(wire) for marker in self.server.private_markers
            )
            tools = {t["function"]["name"] for t in wire.get("tools", [])}
            obs = [m for m in wire["messages"] if m["role"] == "tool"]
            if tools == {"verify_candidate"}:
                action = "verify_candidate"
            elif not obs and tools == {"query_pending"}:
                action = "query_pending"
            elif len(obs) == 1 and json.loads(obs[0]["content"]) == {
                "hasPendingAssignment": False
            }:
                action = "FINISH"
            else:
                raise ValueError("unexpected fixture request")
            self.server.receipts.append((label, action))
            if (
                label == "A"
                and action == "query_pending"
                and self.server.hold_early
                and not self.server.release.wait(10)
            ):
                raise ValueError(
                    "fixture failed to release the bounded response on time"
                )
            if action == "FINISH":
                message = {"role": "assistant", "content": "FINISH"}
                reason = "stop"
            else:
                message = {
                    "role": "assistant",
                    "content": None,
                    "tool_calls": [
                        {
                            "id": "public-fixture",
                            "type": "function",
                            "function": {"name": action, "arguments": "{}"},
                        }
                    ],
                }
                reason = "tool_calls"
            body = json.dumps(
                {
                    "id": "fixture",
                    "model": MODEL,
                    "choices": [
                        {"index": 0, "message": message, "finish_reason": reason}
                    ],
                    "usage": {"prompt_tokens": 18, "completion_tokens": 6},
                }
            ).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (KeyError, TypeError, ValueError, AssertionError):
            self.send_error(422, "Unexpected closed fixture payload")


class Router(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        if not self.path.startswith("/internal/runtime/staff-assistant/"):
            self.send_error(404)
            return
        received_at = time.perf_counter()
        target = self.server.active
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        body = json.loads(raw)
        conn = http.client.HTTPConnection(
            "127.0.0.1", self.server.ports[target], timeout=18
        )
        try:
            headers = {
                k: v
                for k, v in self.headers.items()
                if k.lower() not in {"host", "connection", "transfer-encoding"}
            }
            conn.request("POST", self.path, body=raw, headers=headers)
            response = conn.getresponse()
            data = response.read()
            self.server.events.append(
                {
                    "route": self.server.label,
                    "received": received_at,
                    "instance": target,
                    "path": self.path.rsplit("/", 1)[-1],
                    "runId": body.get("runId"),
                    "phase": body.get("phase"),
                    "status": response.status,
                }
            )
            self.send_response(response.status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        finally:
            conn.close()


class Actor:
    def __init__(self, port, username, password):
        self.root = f"http://127.0.0.1:{port}"
        self.cookies = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(self.cookies),
        )
        self.request(
            "/api/v1/auth/internal/login",
            "POST",
            {"username": username, "password": password},
        )

    def request(self, path, method="GET", body=None, headers=None, expected=200):
        h = {"Content-Type": "application/json", **(headers or {})}
        if method != "GET":
            token = next(
                (c.value for c in self.cookies if c.name == "XSRF-TOKEN"), None
            )
            if token:
                h["X-XSRF-TOKEN"] = token
        req = urllib.request.Request(
            self.root + path,
            method=method,
            headers=h,
            data=None if body is None else json.dumps(body).encode(),
        )
        try:
            resp = self.http.open(req, timeout=15)
        except urllib.error.HTTPError as e:
            resp = e
        with resp:
            value = json.loads(resp.read())
            if resp.status != expected:
                raise ValueError(
                    f"{method} {path} expected {expected}, received {resp.status}: {value.get('code')}"
                )
            return value

    def accept(self):
        state = self.request(BASE + "/dispatch-advice/context")
        assert state["enabled"]
        return self.request(
            BASE + "/dispatch-advice/turns",
            "POST",
            headers={
                "X-Expected-Staff-Session": state["sessionContext"],
                "Idempotency-Key": str(uuid.uuid4()),
            },
            expected=202,
        )

    def terminal(self, path, run):
        until = time.monotonic() + 70
        while time.monotonic() < until:
            result = self.request(path + "/" + run)
            if result["status"] in ("SUCCEEDED", "FAILED"):
                return result
            time.sleep(0.12)
        raise TimeoutError("Terminal state not received for isolated test task")

    def bind(self):
        setting = self.request(BASE + "/admin/model-setting")
        guard = {
            "X-Expected-Staff-Session": setting["sessionContext"],
            "X-Expected-Model-Revision": str(setting["modelConfigRevision"]),
        }
        candidate = self.request(
            BASE + "/turns",
            "POST",
            {"purpose": "CANDIDATE_CHECK", "modelId": MODEL},
            {**guard, "Idempotency-Key": str(uuid.uuid4())},
            expected=202,
        )
        assert (
            self.terminal(BASE + "/turns", candidate["turnId"])["status"] == "SUCCEEDED"
        )
        changed = self.request(
            BASE + "/admin/model-setting",
            "PUT",
            {"modelId": MODEL, "verifiedTurnId": candidate["turnId"]},
            guard,
        )
        assert (
            changed["changed"]
            and changed["modelConfigRevision"] == setting["modelConfigRevision"] + 1
        )
        return changed["modelConfigRevision"]


def millis(start):
    return round((time.perf_counter() - start) * 1000, 1)


def run_strategy(args, name, out):
    with ExitStack() as life:
        pairs = [
            (TENANT, COMMUNITY),
            *((str(uuid.uuid4()), str(uuid.uuid4())) for _ in range(2)),
        ]
        env = {
            k: v
            for k, v in os.environ.items()
            if k.upper()
            in {
                "PATH",
                "SYSTEMROOT",
                "WINDIR",
                "TEMP",
                "TMP",
                "HOME",
                "USERPROFILE",
                "LANG",
                "LC_ALL",
                "LOCALAPPDATA",
                "APPDATA",
                "COMSPEC",
                "PATHEXT",
                "JAVA_HOME",
            }
        }
        env.update(
            NO_PROXY="*",
            no_proxy="*",
            PYTHONUTF8="1",
            PYTHONDONTWRITEBYTECODE="1",
            SERVICE_AUTH_KEY_ACTIVE=secrets.token_hex(32),
            SERVICE_AUTH_KEY_PREVIOUS="",
            DEEPSEEK_API_KEY="",
            P017_UNIFIED_GATEWAY_ENABLED="true",
            P017_DISPATCH_ADVICE_ENABLED="true",
            P017_MODEL_CATALOG_PATH=str(ROOT / "config/model_catalog.json"),
            P017_DISPATCH_ADVICE_SCOPES=",".join(t + "/" + c for t, c in pairs),
        )
        dbname = "p017-rollout-" + uuid.uuid4().hex[:12]
        docker(
            "run",
            "--rm",
            "--pull=never",
            "-d",
            "--name",
            dbname,
            "-e",
            "POSTGRES_HOST_AUTH_METHOD=trust",
            "-p",
            "127.0.0.1::5432",
            "--mount",
            f"type=bind,source={ROOT / 'infra/compose/pg-init'},target=/docker-entrypoint-initdb.d,readonly",
            "postgres:18.4",
        )
        life.callback(
            subprocess.run, ["docker", "stop", "-t", "2", dbname], capture_output=True
        )
        dbport = docker("port", dbname, "5432/tcp").split(":")[-1]

        def db(sql):
            return docker(
                "exec",
                "-i",
                dbname,
                "psql",
                "-XAtq",
                "-v",
                "ON_ERROR_STOP=1",
                "-U",
                "postgres",
                "-d",
                "property_app",
                sql=sql,
            )

        for _ in range(100):
            try:
                if db("SELECT 1;") == "1":
                    break
            except subprocess.CalledProcessError:
                pass
            time.sleep(0.25)
        else:
            raise RuntimeError("Database initialization failed")
        provider = serve(life, Provider)
        provider.receipts = []
        provider.hold_early = False
        provider.release = threading.Event()
        life.callback(provider.release.set)
        provider.private_markers = [v for pair in pairs for v in pair]
        ports = {}
        for label in ("A", "B"):
            p = free_port()
            ports[label] = p
            boot(
                life,
                [
                    args.python,
                    "-m",
                    "uvicorn",
                    "main:app",
                    "--app-dir",
                    "src",
                    "--host",
                    "127.0.0.1",
                    "--port",
                    str(p),
                ],
                {
                    **env,
                    "P017_GATEWAY_RELEASE": "rollout-fixture-" + label,
                    "MODEL_GATEWAY_MODEL": MODEL,
                    "MODEL_GATEWAY_BASE_URL": f"http://127.0.0.1:{provider.server_port}/{label}",
                    "MODEL_GATEWAY_API_KEY": secrets.token_hex(16),
                    "AGENT_RUNTIME_DATABASE_URL": "",
                },
                ROOT / "agent-runtime",
                out / f"{name}-runtime-{label}.log",
                f"http://127.0.0.1:{p}/livez",
            )
        events = []
        primary = serve(life, Router)
        drain = serve(life, Router)
        for router, lbl in [(primary, "primary"), (drain, "drain")]:
            router.ports = ports
            router.active = "A"
            router.label = lbl
            router.events = events
        upstream = f"http://127.0.0.1:{primary.server_port}"

        def java(i, worker, tag, cutoff=None):
            p = free_port()
            t, c = pairs[i]
            settings = dict(
                env,
                SERVER_ADDRESS="127.0.0.1",
                SERVER_PORT=str(p),
                POSTGRES_HOST="127.0.0.1",
                POSTGRES_PORT=dbport,
                AGENT_RUNTIME_URL=upstream,
                APP_SEED_TENANT_ID=t,
                APP_SEED_COMMUNITY_ID=c,
                APP_BACKGROUND_DISPATCHERS_SCHEDULING_ENABLED="true"
                if worker
                else "false",
                SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="6",
                SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE="1",
            )
            if cutoff:
                settings.update(
                    P017_DRAIN_RUNTIME_URL=f"http://127.0.0.1:{drain.server_port}",
                    P017_DRAIN_ACCEPTED_BEFORE=cutoff,
                )
            proc = boot(
                life,
                [
                    "java",
                    "-Xms32m",
                    "-Xmx256m",
                    "-XX:ActiveProcessorCount=2",
                    "-XX:+UseSerialGC",
                    "-jar",
                    str(args.jar.resolve()),
                ],
                settings,
                ROOT / "apps/server",
                out / f"{name}-java-{tag}.log",
                f"http://127.0.0.1:{p}/actuator/health",
            )
            return p, proc

        api_ports = [java(0, False, "api1")[0]]
        for i, (t, c) in enumerate(pairs):
            if i:
                db(
                    f"INSERT INTO tenant(id,name,status) VALUES('{t}','合成物业{i + 1}','ACTIVE');"
                    f"INSERT INTO community(id,tenant_id,name,status) VALUES('{c}','{t}','合成小区{i + 1}','ACTIVE');"
                )
                api_ports.append(java(i, False, f"api{i + 1}")[0])
            for account, role in [
                (f"admin-{i}", "ROLE-001"),
                (f"employee-{i}", "ROLE-002"),
            ]:
                actor = uuid.uuid4()
                db(
                    f"INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) "
                    f"SELECT '{actor}','{t}','{c}','{account}','合成账号',password_hash,'ACTIVE',0 FROM internal_account WHERE username='seed-admin';"
                    f"INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(gen_random_uuid(),'{actor}','{t}','{role}');"
                )
        with ZipFile(args.jar) as jar:
            seed = jar.read(
                "BOOT-INF/classes/db/migration/V5__seed_internal_admin.sql"
            ).decode()
        password = re.search(r"密码 (\S+) 为本地", seed)[1]

        def actors():
            return (
                [
                    Actor(port, f"admin-{i}", password)
                    for i, port in enumerate(api_ports)
                ],
                [
                    Actor(port, f"employee-{i}", password)
                    for i, port in enumerate(api_ports)
                ],
            )

        # Explicit separate observation of this repository's startup cleanup on a shared DB.
        first_admins, first_staff = actors()
        previous_sessions = first_admins + first_staff
        for i, actor in enumerate(previous_sessions):
            me = actor.request("/api/v1/auth/internal/me")
            assert (me["tenantId"], me["communityId"]) == pairs[i % 3]
        cutoff = db(
            """SELECT to_char((clock_timestamp()+interval '75 seconds') AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"');"""
        )
        before_boot = time.perf_counter()
        java(0, True, "active-worker", cutoff if name == "drain" else None)
        worker_start_ms = millis(before_boot)
        statuses = []
        for actor in previous_sessions:
            try:
                actor.request("/api/v1/auth/internal/me")
                statuses.append(200)
            except ValueError as fail:
                if "received 401" not in str(fail):
                    raise
                statuses.append(401)
        # Measured rollout begins only after every Java process is ready and all six users have fresh sessions.
        admins, staff = actors()
        for i, actor in enumerate(admins):
            me = actor.request("/api/v1/auth/internal/me")
            assert (me["tenantId"], me["communityId"]) == pairs[i]
        # Characterize the upgraded, never-sealed default separately from the bound rollout.
        legacy = []
        for i, actor in enumerate(staff):
            t, c = pairs[i]
            assert (
                db(
                    f"SELECT version=1 AND deployment_fingerprint IS NULL AND verified_turn_id IS NULL "
                    f"FROM assistant_model_setting WHERE tenant_id='{t}' AND community_id='{c}';"
                )
                == "t"
            )
            provider.release.clear()
            provider.hold_early = True
            before = len(provider.receipts)
            run = actor.accept()
            for _ in range(60):
                if provider.receipts[before:] == [("A", "query_pending")]:
                    break
                time.sleep(0.08)
            assert provider.receipts[before:] == [("A", "query_pending")]
            primary.active = "B"
            provider.hold_early = False
            provider.release.set()
            result = actor.terminal(BASE + "/dispatch-advice/turns", run["turnId"])
            assert result["status"] == "SUCCEEDED" and run["modelConfigRevision"] == 1
            assert provider.receipts[before:] == [
                ("A", "query_pending"),
                ("B", "FINISH"),
            ]
            assert (
                db(
                    f"SELECT deployment_fingerprint IS NULL FROM assistant_turn WHERE turn_id='{run['turnId']}';"
                )
                == "t"
            )
            legacy.append(
                {
                    "community": i + 1,
                    "setting_revision": 1,
                    "bound": False,
                    "result": result["status"],
                    "observed_supplier_routes": ["A/query_pending", "B/FINISH"],
                }
            )
            primary.active = "A"
        initial_calls = len(provider.receipts)
        for admin in admins:
            assert admin.bind() == 2
        assert provider.receipts[initial_calls:] == [("A", "verify_candidate")] * 3
        past = len(provider.receipts)

        def remaining():
            return float(
                db(
                    f"SELECT extract(epoch FROM ('{cutoff}'::timestamptz-clock_timestamp()));"
                )
            )

        seconds = remaining()
        if seconds < 7:
            raise RuntimeError(
                "Not enough time to form a pre-cut cohort after slow startup; rerun on an idle host"
            )
        time.sleep(seconds - 5.5)
        provider.release.clear()
        provider.hold_early = True
        prior = [actor.accept() for actor in staff]
        assert all(x["modelConfigRevision"] == 2 for x in prior)
        staff[1].request(
            BASE + "/dispatch-advice/turns/" + prior[0]["turnId"], expected=404
        )
        for _ in range(60):
            if provider.receipts[past:].count(("A", "query_pending")) >= 2:
                break
            time.sleep(0.05)
        assert provider.receipts[past:].count(("A", "query_pending")) == 2
        old_stages = db(
            "SELECT stage||':'||count(*) FROM assistant_dispatch_advice WHERE stage NOT IN ('FAILED','SUCCEEDED') GROUP BY stage ORDER BY stage;"
        ).splitlines()
        assert set(old_stages) == {"SENDING:2", "READY_DECISION:1"}, old_stages
        while True:
            delta = remaining()
            if delta <= 0:
                break
            time.sleep(min(delta, 0.25))
        switch = time.perf_counter()
        primary.active = "B"
        n0 = len(provider.receipts)
        provider.hold_early = False
        provider.release.set()
        later = [actor.accept() for actor in staff]
        cohort = []
        for batch in [prior, later]:
            ids = ",".join("'" + t["turnId"] + "'" for t in batch)
            cohort.append(
                int(
                    db(
                        f"SELECT count(*) FROM assistant_turn WHERE turn_id IN ({ids}) AND created_at<='{cutoff}'::timestamptz;"
                    )
                )
            )
        assert cohort == [3, 0], cohort
        tasks = [
            (i, kind, obj["turnId"])
            for kind, batch in [("pre", prior), ("post", later)]
            for i, obj in enumerate(batch)
        ]

        def finish(item):
            i, kind, turn = item
            result = staff[i].terminal(BASE + "/dispatch-advice/turns", turn)
            return {
                "community": i + 1,
                "cohort": kind,
                "status": result["status"],
                "failure": result.get("failureReason"),
                "seen_terminal_ms": millis(switch),
                "turnId": turn,
            }

        with ThreadPoolExecutor(max_workers=6) as pool:
            terminal = list(pool.map(finish, tasks))
        drained_at = millis(switch)
        before_recovery = provider.receipts[n0:]
        for row in terminal:
            success = name == "drain" and row["cohort"] == "pre"
            assert (row["status"], row["failure"]) == (
                ("SUCCEEDED", None) if success else ("FAILED", "DEPLOYMENT_CHANGED")
            ), row
            deliveries = [
                e
                for e in events
                if e["runId"] == row["turnId"] and e["path"] == "decision"
            ]
            row["decision_routes"] = [
                f"{e['route']}/{e['instance']}:{e['status']}" for e in deliveries
            ]
            if success:
                assert len(deliveries) == 2 and all(
                    (x["route"] == "drain" or x["received"] < switch)
                    and x["instance"] == "A"
                    and x["status"] == 200
                    for x in deliveries
                )
            else:
                assert not any(
                    x["route"] == "drain" and x["status"] == 200 for x in deliveries
                )
            del row["turnId"]
        if name == "cold":
            assert before_recovery == []
        else:
            assert sorted(before_recovery) == sorted(
                [("A", "query_pending")] + [("A", "FINISH")] * 3
            ), before_recovery
        recoveries = []
        for i, admin in enumerate(admins):
            started = millis(switch)
            before = len(provider.receipts)
            assert admin.bind() == 3
            trial = staff[i].accept()
            result = staff[i].terminal(BASE + "/dispatch-advice/turns", trial["turnId"])
            assert (
                result["status"] == "SUCCEEDED" and result["modelConfigRevision"] == 3
            )
            assert provider.receipts[before:] == [
                ("B", "verify_candidate"),
                ("B", "query_pending"),
                ("B", "FINISH"),
            ]
            recoveries.append(
                {
                    "community": i + 1,
                    "admin_started_ms": started,
                    "recovered_ms": millis(switch),
                    "required_admin_writes": [
                        "verify_current_deployment",
                        "save_same_model",
                    ],
                    "new_run_status": result["status"],
                }
            )
        return {
            "strategy": name,
            "cutoff_utc": cutoff,
            "worker_start_ms_before_measured_cutover": worker_start_ms,
            "earlier_session_statuses_after_extra_java_start": statuses,
            "initial_unbound_compatibility": legacy,
            "pre_cut_stages": old_stages,
            "pre_cut_employee_supplier_calls": 2,
            "rejected_by_cohort": {
                cohort: {
                    "accepted": sum(row["cohort"] == cohort for row in terminal),
                    "rejected": sum(
                        row["cohort"] == cohort and row["status"] == "FAILED"
                        for row in terminal
                    ),
                }
                for cohort in ("pre", "post")
            },
            "last_pre_cut_terminal_ms": max(
                row["seen_terminal_ms"] for row in terminal if row["cohort"] == "pre"
            ),
            "all_prior_settings_terminal_ms": drained_at,
            "cohorts": terminal,
            "pre_rebind_supplier_sends": len(before_recovery),
            "recovery": recoveries,
            "probe_counts": {
                k: sum(
                    e["path"] == "deployment-profile" and e["route"] == k
                    for e in events
                )
                for k in ("primary", "drain")
            },
            "external_cost": 0,
            "human_participants": 0,
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--jar",
        type=Path,
        default=ROOT / "apps/server/target/server-0.1.0-SNAPSHOT.jar",
    )
    parser.add_argument("--python", default=sys.executable)
    parser.add_argument("--strategy", choices=["cold", "drain", "both"], default="both")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    dest = args.output.resolve()
    if dest.exists() or not args.jar.is_file():
        parser.error("Choose a new output and an existing JAR")
    dest.parent.mkdir(parents=True, exist_ok=True)
    report = {
        "started_at": datetime.now(UTC).isoformat(),
        "jar_sha256": hashlib.sha256(args.jar.read_bytes()).hexdigest(),
        "topology": "3 distinct active tenant/community scopes; 3 authenticated Spring APIs + 1 shared dispatcher, 2 real Runtimes and a loopback deterministic upstream",
        "strategies": [],
    }
    for name in ["cold", "drain"] if args.strategy == "both" else [args.strategy]:
        report["strategies"].append(run_strategy(args, name, dest.parent))
        dest.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", "utf8")
        print(
            f"PASS {name}: three communities' cutover, guarded traffic and recovery",
            flush=True,
        )


if __name__ == "__main__":
    main()
