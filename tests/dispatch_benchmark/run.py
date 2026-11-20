"""Compare three staff routes using a new local database and a deterministic supplier."""

import argparse
import functools
import hashlib
import http.client
import http.server
import json
import os
import re
import secrets
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from contextlib import ExitStack
from pathlib import Path
from statistics import median
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JAVA = ROOT / "apps/server"
RUNTIME = ROOT / "agent-runtime"
TENANT = "11111111-1111-1111-1111-111111111111"
COMMUNITY = "22222222-2222-2222-2222-222222222222"
LOCAL_HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def docker(*args, sql=None):
    return subprocess.check_output(
        ["docker", *args], input=sql, text=True, encoding="utf-8"
    ).strip()


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class Supplier(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        try:
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            assert self.path.endswith("/chat/completions")
            tools = {t["function"]["name"] for t in body.get("tools", [])}
            observations = [m for m in body["messages"] if m["role"] == "tool"]
            if not observations:
                assert tools == {"query_pending"}
                action = "query_pending"
            else:
                assert len(observations) == 1
                value = json.loads(observations[0]["content"])
                assert (
                    set(value) == {"hasPendingAssignment"}
                    and type(value["hasPendingAssignment"]) is bool
                )
                action = (
                    "list_candidates" if value["hasPendingAssignment"] else "FINISH"
                )
                assert action == "FINISH" or action in tools
            text = json.dumps(body, ensure_ascii=False)
            assert not any(
                marker in text
                for marker in [TENANT, COMMUNITY, "BENCH-PRIVATE", "合成维修员"]
            )
            self.server.calls.append(action)
            message = {"role": "assistant", "content": "FINISH"}
            reason = "stop"
            if action != "FINISH":
                message = {
                    "role": "assistant",
                    "content": None,
                    "tool_calls": [
                        {
                            "id": "bench-read",
                            "type": "function",
                            "function": {"name": action, "arguments": "{}"},
                        }
                    ],
                }
                reason = "tool_calls"
            result = {
                "id": "fixture",
                "model": body["model"],
                "choices": [{"index": 0, "message": message, "finish_reason": reason}],
                "usage": {"prompt_tokens": 18, "completion_tokens": 6},
            }
            payload = json.dumps(result).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        except (AssertionError, KeyError, TypeError, ValueError):
            self.send_error(422, "Unexpected synthetic decision request")


class Front(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def forward(self):
        if self.command not in {"GET", "HEAD"} and not (
            self.command == "POST"
            and self.path.split("?", 1)[0]
            in {
                "/api/v1/auth/internal/login",
                "/api/v1/staff-assistant/dispatch-advice/turns",
            }
        ):
            self.server.blocked_writes.append(
                self.command + " " + self.path.split("?", 1)[0]
            )
            self.send_error(403, "Benchmark does not permit business writes")
            return
        conn = http.client.HTTPConnection(
            "127.0.0.1", self.server.java_port, timeout=15
        )
        try:
            data = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            headers = {
                k: v
                for k, v in self.headers.items()
                if k.lower() not in {"host", "connection", "transfer-encoding"}
            }
            conn.request(self.command, self.path, data, headers)
            resp = conn.getresponse()
            body = resp.read()
            self.send_response(resp.status)
            for k, v in resp.getheaders():
                if k.lower() not in {
                    "content-length",
                    "connection",
                    "server",
                    "date",
                    "transfer-encoding",
                }:
                    self.send_header(k, v)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            try:
                self.wfile.write(body)
            except (ConnectionAbortedError, ConnectionResetError, BrokenPipeError):
                # Closing a measured tab may cancel a separate background refresh.
                pass
        finally:
            conn.close()

    def do_GET(self):
        if self.path == "/__benchmark_calls":
            payload = json.dumps(self.server.supplier.calls).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
            return
        if self.path.startswith("/api/"):
            return self.forward()
        if "." not in self.path:
            self.path = "/index.html"
        return super().do_GET()

    do_POST = forward
    do_PUT = forward
    do_PATCH = forward
    do_DELETE = forward


def serve(stack, handler):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    stack.callback(server.server_close)
    stack.callback(server.shutdown)
    return server


def boot(stack, args, env, cwd, log, ready_url):
    stream = stack.enter_context(log.open("wb"))
    p = subprocess.Popen(
        args, cwd=cwd, env=env, stdout=stream, stderr=subprocess.STDOUT
    )

    def stop():
        if p.poll() is None:
            p.terminate()
            try:
                p.wait(timeout=10)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait()

    stack.callback(stop)
    for _ in range(180):
        if p.poll() is not None:
            break
        try:
            with LOCAL_HTTP.open(ready_url, timeout=1) as res:
                if res.status == 200:
                    return p
        except (OSError, urllib.error.URLError):
            time.sleep(0.4)
    raise RuntimeError(f"Service not ready at {ready_url}. See {log}")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument(
        "--jar", type=Path, default=JAVA / "target/server-0.1.0-SNAPSHOT.jar"
    )
    ap.add_argument(
        "--python",
        default=sys.executable,
        help="Runtime Python 3.13 with locked dependencies",
    )
    ap.add_argument("--web-dist", type=Path, default=ROOT / "apps/web/dist")
    ap.add_argument("--output", type=Path, required=True)
    ap.add_argument("--repetitions", type=int, default=3)
    ap.add_argument(
        "--endpoint",
        choices=["handoff", "lookup"],
        default="handoff",
        help="handoff starts at the dashboard; lookup reproduces the earlier task-page comparison",
    )
    modes = ap.add_mutually_exclusive_group()
    modes.add_argument(
        "--human",
        action="store_true",
        help="open a headed local browser for a real participant",
    )
    modes.add_argument(
        "--check-human-package",
        action="store_true",
        help="automate the participant controls and label the evidence as a package smoke test",
    )
    ap.add_argument(
        "--participant",
        type=int,
        choices=range(1, 100),
        metavar="1..99",
        help="anonymous counterbalance number, required with --human",
    )
    ap.add_argument(
        "--before-rule-ui",
        action="store_true",
        help="Compare pre-change AI UI with rule API only",
    )
    args = ap.parse_args()
    guided = args.human or args.check_human_package
    if guided and (args.endpoint != "handoff" or not args.participant):
        ap.error("Use --human --participant 1..99 with the handoff endpoint.")
    if args.before_rule_ui and args.endpoint != "lookup":
        ap.error(
            "--before-rule-ui only applies to the historical --endpoint lookup run."
        )
    if (
        args.repetitions < 1
        or not args.jar.is_file()
        or not (args.web_dist / "index.html").is_file()
    ):
        ap.error(
            "Build the application JAR and Web dist first, and request at least one repetition."
        )
    out = args.output.resolve()
    if out.exists():
        ap.error("Report already exists. Choose a new output path for this run.")
    out.parent.mkdir(parents=True, exist_ok=True)
    oskeys = {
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
        "PLAYWRIGHT_BROWSERS_PATH",
    }
    env = {k: v for k, v in os.environ.items() if k.upper() in oskeys}
    env.update(
        NO_PROXY="*",
        no_proxy="*",
        PYTHONDONTWRITEBYTECODE="1",
        PYTHONUTF8="1",
        SERVICE_AUTH_KEY_ACTIVE=secrets.token_hex(32),
        P017_DISPATCH_ADVICE_ENABLED="true",
        P017_DISPATCH_ADVICE_SCOPES=f"{TENANT}/{COMMUNITY}",
        DEEPSEEK_API_KEY="",
        SERVICE_AUTH_KEY_PREVIOUS="",
        MODEL_GATEWAY_MODEL="deepseek-flash",
        P017_UNIFIED_GATEWAY_ENABLED="true",
        P017_MODEL_CATALOG_PATH=str(ROOT / "config/model_catalog.json"),
    )
    with ExitStack() as stack:
        supplier = serve(stack, Supplier)
        supplier.calls = []
        name = "p017-compare-" + uuid.uuid4().hex[:12]
        docker(
            "run",
            "--rm",
            "--pull=never",
            "-d",
            "--name",
            name,
            "-e",
            "POSTGRES_HOST_AUTH_METHOD=trust",
            "-p",
            "127.0.0.1::5432",
            "--mount",
            f"type=bind,source={ROOT / 'infra/compose/pg-init'},target=/docker-entrypoint-initdb.d,readonly",
            "postgres:18.4",
        )
        stack.callback(
            subprocess.run, ["docker", "stop", "-t", "2", name], capture_output=True
        )
        db_port = docker("port", name, "5432/tcp").split(":")[-1]
        for _ in range(100):
            ready = subprocess.run(
                [
                    "docker",
                    "exec",
                    name,
                    "psql",
                    "-U",
                    "postgres",
                    "-d",
                    "property_app",
                    "-Atqc",
                    "select 1",
                ],
                capture_output=True,
                check=False,
            )
            if ready.returncode == 0 and ready.stdout.strip() == b"1":
                break
            time.sleep(0.2)
        else:
            raise RuntimeError("Disposable database did not finish its initialization.")

        def db(sql):
            return docker(
                "exec",
                "-i",
                name,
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

        py_port, java_port = free_port(), free_port()
        boot(
            stack,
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
                str(py_port),
            ],
            {
                **env,
                "MODEL_GATEWAY_BASE_URL": f"http://127.0.0.1:{supplier.server_port}",
                "MODEL_GATEWAY_API_KEY": secrets.token_hex(16),
                "AGENT_RUNTIME_DATABASE_URL": "",
            },
            RUNTIME,
            out.parent / "compare-runtime.log",
            f"http://127.0.0.1:{py_port}/livez",
        )
        boot(
            stack,
            ["java", "-jar", str(args.jar.resolve())],
            {
                **env,
                "POSTGRES_HOST": "127.0.0.1",
                "POSTGRES_PORT": db_port,
                "SERVER_ADDRESS": "127.0.0.1",
                "SERVER_PORT": str(java_port),
                "AGENT_RUNTIME_URL": f"http://127.0.0.1:{py_port}",
            },
            JAVA,
            out.parent / "compare-java.log",
            f"http://127.0.0.1:{java_port}/actuator/health",
        )
        front = serve(
            stack, functools.partial(Front, directory=str(args.web_dist.resolve()))
        )
        front.java_port = java_port
        front.supplier = supplier
        front.blocked_writes = []
        building, unit, pending = (str(uuid.uuid4()) for _ in range(3))
        candidates = ["合成维修员甲", "合成维修员乙"]
        with ZipFile(args.jar) as server_archive:
            seed = server_archive.read(
                "BOOT-INF/classes/db/migration/V5__seed_internal_admin.sql"
            ).decode("utf8")
        pwd = re.search(r"密码 (\S+) 为本地", seed)[1]
        for login, display, role in [
            ("compare-csr", "合成客服", "ROLE-002"),
            ("compare-a", candidates[0], "ROLE-004"),
            ("compare-b", candidates[1], "ROLE-004"),
        ]:
            actor = uuid.uuid4()
            db(f"""INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)
                   SELECT '{actor}','{TENANT}','{COMMUNITY}','{login}','{display}',password_hash,'ACTIVE',0
                   FROM internal_account WHERE username='seed-admin';
                   INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(gen_random_uuid(),'{actor}','{TENANT}','{role}');""")
        db(f"""INSERT INTO building(id,tenant_id,community_id,name,code) VALUES('{building}','{TENANT}','{COMMUNITY}','基准楼','BM');
               INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)
               VALUES('{unit}','{TENANT}','{COMMUNITY}','{building}','101',80,0);""")
        prefix = "INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,contact_phone,status,risk_level,version,created_at,updated_at)"
        db(f"""{prefix} SELECT gen_random_uuid(),'{TENANT}','{COMMUNITY}','{unit}','BENCH-PRIVATE-'||i,
            '维修','基准样本','13800000001','PENDING_INFO','NORMAL',0,now(),now() FROM generate_series(1,21) AS i;""")
        report = {
            "supplier": "isolated HTTP fixture",
            "role": "ROLE-002",
            "before_rule_ui": args.before_rule_ui,
            "endpoint": args.endpoint,
            "measurement": "human"
            if args.human
            else "human-package-smoke-automation"
            if args.check_human_package
            else "browser-automation",
            "artifacts": {
                "springJar_sha256": hashlib.sha256(args.jar.read_bytes()).hexdigest(),
                "webIndex_sha256": hashlib.sha256(
                    (args.web_dist / "index.html").read_bytes()
                ).hexdigest(),
            },
            "samples": [],
            "warmup_samples": [],
            "actual_external_cost": 0,
        }

        def prepare_scene(scene):
            db(f"DELETE FROM work_order WHERE id='{pending}'")
            db(f"""UPDATE internal_account SET status='{"DISABLED" if scene == "no_candidates" else "ACTIVE"}'
                   WHERE tenant_id='{TENANT}' AND community_id='{COMMUNITY}' AND username IN ('compare-a','compare-b')""")
            if scene != "no_orders":
                db(f"""{prefix} VALUES('{pending}','{TENANT}','{COMMUNITY}','{unit}','BENCH-PRIVATE-P',
                    '维修','基准样本','13800000001','PENDING_ASSIGNMENT','NORMAL',0,now(),now());""")

        scenes = ["ready", "no_candidates", "no_orders"]
        methods = ["original", "rule", "assistant"]
        if args.endpoint == "lookup":
            schedule = [
                (s, None)
                for s in (["ready", "no_orders"] if args.before_rule_ui else scenes)
            ]
        elif guided:
            number = args.participant - 1
            direction = -1 if number % 2 else 1
            schedule = [
                (
                    scenes[(slot + block + number // 3) % 3],
                    methods[(direction * slot + 2 * direction * block + number) % 3],
                )
                for block in range(3)
                for slot in range(3)
            ]
            assert len(set(schedule)) == 9
            report["participant"] = args.participant
        else:
            schedule = [(s, None) for s in scenes]

        for index, (scene, human_method) in enumerate(schedule):
            prepare_scene(scene)
            has_work = scene != "no_orders"
            eligible = sorted(candidates) if scene == "ready" else []
            start_calls = len(supplier.calls)
            case = {
                "origin": f"http://127.0.0.1:{front.server_port}",
                "password": pwd,
                "hasWork": has_work,
                "scene": scene,
                "names": eligible,
                "targetName": candidates[1],
                "targetNo": "BENCH-PRIVATE-P",
                "targetId": pending,
                "reason": "本次合成任务按值班安排处理",
                "repetitions": args.repetitions,
                "beforeRule": args.before_rule_ui,
                "humanMethod": human_method,
                "smokeHuman": args.check_human_package,
                "trial": index + 1,
            }
            proc = subprocess.run(
                [
                    "node",
                    str(
                        HERE
                        / (
                            "measure.mjs"
                            if args.endpoint == "lookup"
                            else "handoff.mjs"
                        )
                    ),
                ],
                input=json.dumps(case).encode("utf8"),
                env=env,
                cwd=ROOT,
                stdout=subprocess.PIPE,
                timeout=1000 if guided else max(210, 65 * (args.repetitions + 1)),
                check=True,
            )
            rows = json.loads(proc.stdout)
            recorded_actions = []
            for row in rows:
                calls = row["supplier_actions"]
                recorded_actions.extend(calls)
                expected_calls = (
                    ["query_pending", "list_candidates" if has_work else "FINISH"]
                    if row["route"] == "assistant"
                    else []
                )
                if calls != expected_calls:
                    row["correct"] = False
                    row.setdefault("failure", "Unexpected calls at supplier boundary")
                row.update(
                    scenario=scene,
                    model_calls=len(calls),
                    fixture_input_tokens=18 * len(calls),
                    fixture_output_tokens=6 * len(calls),
                )
                target = "warmup_samples" if row.pop("warmup") else "samples"
                report[target].append(row)
            if recorded_actions != supplier.calls[start_calls:]:
                raise AssertionError(
                    "Supplier received calls outside measured requests"
                )
            expected_orders = int(has_work)
            actual_orders = int(
                db(
                    f"SELECT count(*) FROM work_order WHERE id='{pending}' AND status='PENDING_ASSIGNMENT'"
                )
            )
            if actual_orders != expected_orders:
                raise AssertionError(
                    "The application changed the synthetic target order"
                )
            if guided:
                # Keep finished anonymous trials even if the participant quits later.
                out.write_text(
                    json.dumps(report, indent=2, ensure_ascii=False) + "\n",
                    encoding="utf8",
                )
        summaries = []
        for scene in dict.fromkeys(s for s, _ in schedule):
            for method in methods:
                samples = [
                    v
                    for v in report["samples"]
                    if v["scenario"] == scene and v["route"] == method
                ]
                summaries.append(
                    {
                        "scenario": scene,
                        "route": method,
                        "samples": len(samples),
                        "correct": sum(v["correct"] for v in samples),
                        "median_ms": round(median(v["elapsed_ms"] for v in samples), 1),
                        "clicks": [v["clicks"] for v in samples],
                        "supplier_calls": sum(v["model_calls"] for v in samples),
                    }
                )
        report["summary"] = summaries
        report["denied_writes"] = front.blocked_writes
        out.write_text(
            json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf8"
        )
        if args.human:
            count = sum(row["correct"] for row in report["samples"])
            print(
                f"已记录 {len(report['samples'])} 次真人试验，符合预定终点 {count} 次。报告：{out}"
            )
            return
        if not all(
            row["correct"]
            for batch in (report["samples"], report["warmup_samples"])
            for row in batch
        ):
            raise SystemExit("Unexpected product result. See per-run output.")
        print(f"PASS: {len(report['samples'])} measured samples. Report: {out}")


if __name__ == "__main__":
    main()
