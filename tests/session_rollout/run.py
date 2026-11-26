"""Verify shared Spring JDBC sessions across two real, concurrently running JARs."""

import argparse
import base64
import binascii
import hashlib
import http.client
import json
import os
import re
import secrets
import subprocess
import sys
import threading
import time
import uuid
from contextlib import ExitStack
from dataclasses import dataclass, field
from http.cookies import SimpleCookie
from pathlib import Path
from urllib.parse import unquote
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tests/dispatch_benchmark"))
from run import boot, docker, free_port

JAVA = ROOT / "apps/server"
TENANT = "11111111-1111-1111-1111-111111111111"
COMMUNITY = "22222222-2222-2222-2222-222222222222"
STAFF = "session-rollout-finance"
DISABLE_TARGET = "session-rollout-disable"
OWNER_PHONE = "13800000081"
READY_MARKER = "ReadinessState changed to ACCEPTING_TRAFFIC"
SYSTEM_ENV = {
    "PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "HOME", "USERPROFILE",
    "LANG", "LC_ALL", "LOCALAPPDATA", "APPDATA", "COMSPEC", "PATHEXT", "JAVA_HOME",
}


class FixtureFailure(RuntimeError):
    """An evidence-safe test setup failure."""


def check(value, reason):
    if not value:
        raise FixtureFailure(reason)


@dataclass(frozen=True)
class Actor:
    label: str
    login: str = field(repr=False)
    role: str | None = None

    @property
    def path(self):
        return "/api/v1/auth/" + ("owner" if self.role is None else "internal")

    @property
    def id_field(self):
        return "ownerAccountId" if self.role is None else "accountId"


ACTORS = (
    Actor("admin", "seed-admin", "ROLE-001"),
    Actor("employee", STAFF, "ROLE-003"),
    Actor("owner", OWNER_PHONE),
)


@dataclass(frozen=True)
class Session:
    actor: Actor
    account_id: str = field(repr=False)
    session_id: str = field(repr=False)
    cookie_header: str = field(repr=False)
    csrf: str = field(repr=False)


def exchange(port, path, *, method="GET", payload=None, session=None):
    headers = {}
    if payload is not None:
        headers["Content-Type"] = "application/json"
    if session is not None:
        headers["Cookie"] = session.cookie_header
        if method != "GET":
            headers["X-XSRF-TOKEN"] = session.csrf
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    try:
        connection.request(
            method, path, body=None if payload is None else json.dumps(payload).encode(),
            headers=headers,
        )
        response = connection.getresponse()
        body = response.read()
        return response.status, response.headers, json.loads(body) if body else {}
    finally:
        connection.close()


def session_id(value):
    value = unquote(value)
    try:
        return str(uuid.UUID(value))
    except ValueError:
        pass
    try:
        decoded = base64.b64decode(value + "=" * (-len(value) % 4), validate=True)
        return str(uuid.UUID(decoded.decode("ascii")))
    except (binascii.Error, UnicodeError, ValueError):
        raise FixtureFailure("Login did not supply a recognizable JDBC session cookie") from None


def login(port, actor, password):
    key = "phone" if actor.role is None else "username"
    status, headers, body = exchange(
        port, actor.path + "/login", method="POST",
        payload={key: actor.login, "password": password},
    )
    check(status == 200, f"Fixture {actor.label} login returned HTTP {status}")
    jar = SimpleCookie()
    for value in headers.get_all("Set-Cookie", []):
        jar.load(value)
    cookie = jar.get("SESSION") or jar.get("JSESSIONID")
    csrf = jar.get("XSRF-TOKEN")
    check(cookie is not None and csrf is not None, f"Fixture {actor.label} login lacks cookies")
    check(bool(body.get(actor.id_field)), f"Fixture {actor.label} login lacks an account identity")
    return Session(
        actor, body[actor.id_field], session_id(cookie.value),
        f"{cookie.key}={cookie.coded_value}; {csrf.key}={csrf.coded_value}",
        unquote(csrf.value),
    )


def db(name, sql):
    done = subprocess.run(
        [
            "docker", "exec", "-i", name, "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
            "-U", "postgres", "-d", "property_app",
        ],
        input=sql, text=True, encoding="utf-8", capture_output=True, timeout=12, check=False,
    )
    check(done.returncode == 0, "Fixture SQL failed")
    return done.stdout.strip()


def start_database(stack):
    name = "p017-sessions-" + uuid.uuid4().hex[:12]
    docker(
        "run", "--rm", "--pull=never", "-d", "--name", name, "-e",
        "POSTGRES_HOST_AUTH_METHOD=trust", "-p", "127.0.0.1::5432",
        "--mount",
        f"type=bind,source={ROOT / 'infra/compose/pg-init'},target=/docker-entrypoint-initdb.d,readonly",
        "postgres:18.4",
    )
    stack.callback(
        subprocess.run, ["docker", "stop", "-t", "2", name], capture_output=True, timeout=15,
    )
    port = docker("port", name, "5432/tcp").split(":")[-1]
    end = time.monotonic() + 30
    while time.monotonic() < end:
        try:
            if db(name, "SELECT 1") == "1":
                return name, port
        except FixtureFailure:
            pass
        time.sleep(0.2)
    raise FixtureFailure("Disposable PostgreSQL did not finish initialization")


def start_node(stack, jar, db_port, destination):
    port = free_port()
    env = {key: value for key, value in os.environ.items() if key.upper() in SYSTEM_ENV}
    unused_port = free_port()
    env.update(
        NO_PROXY="*", no_proxy="*", POSTGRES_HOST="127.0.0.1", POSTGRES_PORT=db_port,
        SERVER_ADDRESS="127.0.0.1", SERVER_PORT=str(port),
        AGENT_RUNTIME_URL=f"http://127.0.0.1:{unused_port}",
        MINIO_ENDPOINT=f"http://127.0.0.1:{unused_port}",
        SERVICE_AUTH_KEY_ACTIVE=secrets.token_hex(32),
        LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_BOOT_AVAILABILITY="DEBUG",
    )
    proc = boot(
        stack,
        ["java", "-jar", str(jar), "--app.background-dispatchers.scheduling-enabled=false"],
        env, JAVA, destination, f"http://127.0.0.1:{port}/actuator/health",
    )
    # HTTP can accept traffic before Spring completes ApplicationRunner callbacks.
    end = time.monotonic() + 20
    while time.monotonic() < end and proc.poll() is None:
        if READY_MARKER in destination.read_text(encoding="utf-8", errors="replace"):
            return proc, port
        time.sleep(0.1)
    raise FixtureFailure("Spring did not report readiness after startup runners")


def seed(db_name, jar):
    with ZipFile(jar) as archive:
        source = archive.read("BOOT-INF/classes/db/migration/V5__seed_internal_admin.sql").decode()
    match = re.search(r"密码 (\S+) 为本地", source)
    check(match, "Unable to read the synthetic seed credential from the selected JAR")
    actor, disabled, contact, owner = (str(uuid.uuid4()) for _ in range(4))
    db(db_name, f"""
BEGIN;
INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)
 SELECT fixture.id::uuid,'{TENANT}','{COMMUNITY}',fixture.login,'Rollout staff',a.password_hash,'ACTIVE',0
 FROM internal_account a CROSS JOIN (VALUES ('{actor}','{STAFF}'),('{disabled}','{DISABLE_TARGET}'))
   AS fixture(id,login)
 WHERE a.username='seed-admin';
INSERT INTO role_assignment(id,account_id,tenant_id,role)
 VALUES (gen_random_uuid(),'{actor}','{TENANT}','ROLE-003'),
        (gen_random_uuid(),'{disabled}','{TENANT}','ROLE-003');
INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version)
 VALUES ('{contact}','{TENANT}','{COMMUNITY}','Rollout owner','{OWNER_PHONE}',0);
INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)
 SELECT '{owner}','{TENANT}','{COMMUNITY}','{contact}','{OWNER_PHONE}',password_hash,'ACTIVE',0
 FROM internal_account WHERE username='seed-admin';
COMMIT;
""")
    return match.group(1)


def row(db_name, session):
    raw = db(db_name, f"""
SELECT json_build_object(
    'primary', trim(s.primary_id), 'created', s.creation_time,
    'expired', s.expiry_time <= (extract(epoch FROM clock_timestamp()) * 1000)::bigint,
    'securityContext', EXISTS (
        SELECT 1 FROM spring_session_attributes a
        WHERE a.session_primary_id=s.primary_id AND a.attribute_name='SPRING_SECURITY_CONTEXT')
) FROM spring_session s WHERE session_id='{session.session_id}'
""")
    return json.loads(raw) if raw else None


def probe(port, session):
    status, _, body = exchange(port, session.actor.path + "/me", session=session)
    expected_role = session.actor.role
    matches = status == 200 and body.get(session.actor.id_field) == session.account_id
    if matches and expected_role is not None:
        matches = expected_role in body.get("roles", []) and body.get("username") == session.actor.login
    return {"http": status, "matchedIdentity": matches}


def compare_session(db_name, ports, session, original):
    shared = [probe(port, session) for port in ports]
    after = row(db_name, session)
    same_row = bool(
        original and after and original["primary"] == after["primary"]
        and original["created"] == after["created"] and after["securityContext"]
        and not after["expired"]
    )
    return {
        "nodes": shared, "jdbcRowPresent": after is not None, "sameJdbcRow": same_row,
        "passed": same_row and all(node["matchedIdentity"] for node in shared),
    }


def expire(db_name, expired):
    changed = db(db_name, f"""
WITH current_ms AS (SELECT floor(extract(epoch FROM clock_timestamp()) * 1000)::bigint AS now),
 expired AS (
    UPDATE spring_session s
       SET expiry_time=c.now-1000,
           last_access_time=c.now-(s.max_inactive_interval+1)::bigint*1000
      FROM current_ms c WHERE s.session_id='{expired.session_id}' RETURNING s.primary_id
 )
SELECT count(*) FROM expired
""")
    return changed == "1"


def audit_expiry(db_name, ports, password, control):
    target = login(ports[0], ACTORS[1], password)
    control_original = row(db_name, control)
    before = compare_session(db_name, ports, target, row(db_name, target))
    changed = expire(db_name, target)
    statuses = [probe(port, target)["http"] for port in ports]
    after = row(db_name, target)
    untouched = compare_session(db_name, ports, control, control_original)
    return {
        "liveOnBothBefore": before["passed"], "oneTargetRowExpired": changed,
        "targetHttpAfter": statuses, "targetJdbcRowPresentAfter": after is not None,
        "control": untouched,
        "passed": before["passed"] and changed and statuses == [401, 401]
        and (after is None or after["expired"]) and untouched["passed"],
    }


def audit_logout(db_name, ports, password, control):
    target = login(ports[0], ACTORS[1], password)
    control_original = row(db_name, control)
    before = compare_session(db_name, ports, target, row(db_name, target))
    http_logout, _, _ = exchange(
        ports[1], target.actor.path + "/logout", method="POST", session=target
    )
    statuses = [probe(port, target)["http"] for port in ports]
    revoked = row(db_name, target) is None
    untouched = compare_session(db_name, ports, control, control_original)
    return {
        "liveOnBothBefore": before["passed"], "logoutHttpOnNodeB": http_logout,
        "originalCookieHttpAfter": statuses, "targetJdbcRowRemoved": revoked,
        "control": untouched,
        "passed": before["passed"] and http_logout == 204 and statuses == [401, 401]
        and revoked and untouched["passed"],
    }


def audit_disable(db_name, ports, password, admin, control):
    target = login(ports[0], Actor("disable-target", DISABLE_TARGET, "ROLE-003"), password)
    control_original = row(db_name, control)
    admin_original = row(db_name, admin)
    before = compare_session(db_name, ports, target, row(db_name, target))
    status, _, _ = exchange(
        ports[1],
        "/api/v1/admin/accounts/" + str(uuid.UUID(target.account_id)) + "/disable",
        method="POST",
        session=admin,
    )
    statuses = [probe(port, target)["http"] for port in ports]
    revoked = row(db_name, target) is None
    untouched = compare_session(db_name, ports, control, control_original)
    admin_preserved = compare_session(db_name, ports, admin, admin_original)
    return {
        "liveOnBothBefore": before["passed"], "disableHttpOnNodeB": status,
        "originalCookieHttpAfter": statuses, "targetJdbcRowRemoved": revoked,
        "control": untouched, "adminControl": admin_preserved,
        "passed": before["passed"] and status == 204 and statuses == [401, 401]
        and revoked and untouched["passed"] and admin_preserved["passed"],
    }


def monitor_node(port, stop, statuses):
    while not stop.is_set():
        try:
            statuses.append(exchange(port, "/actuator/health")[0])
        except (OSError, http.client.HTTPException, ValueError):
            statuses.append(None)
        stop.wait(0.3)


def scenario(args, report):
    with ExitStack() as stack:
        report["stage"] = "start-isolated-database-and-first-node"
        db_name, db_port = start_database(stack)
        first, first_port = start_node(stack, args.first_jar, db_port, args.output / "node-a.log")
        report["stage"] = "seed-and-open-original-sessions"
        password = seed(db_name, args.first_jar)
        admitted = {}
        for actor in ACTORS:
            session = login(first_port, actor, password)
            original = row(db_name, session)
            check(
                original and not original["expired"] and original["securityContext"]
                and probe(first_port, session)["matchedIdentity"], f"Invalid {actor.label} control setup",
            )
            admitted[actor.label] = (session, original)

        report["stage"] = "start-second-node-with-live-sessions"
        stop = threading.Event()
        statuses = []
        monitor = threading.Thread(target=monitor_node, args=(first_port, stop, statuses), daemon=True)
        monitor.start()
        try:
            second, second_port = start_node(
                stack, args.second_jar, db_port, args.output / "node-b.log"
            )
        finally:
            stop.set()
            monitor.join(timeout=6)
        ports = (first_port, second_port)
        checks = report["checks"]
        checks["oldNodeRemainedOnline"] = {
            "healthSamples": len(statuses),
            "healthFailures": sum(status != 200 for status in statuses),
            "passed": bool(statuses) and all(status == 200 for status in statuses)
            and first.poll() is None and second.poll() is None,
        }
        report["stage"] = "original-cookies"
        checks["existingLogins"] = {
            label: compare_session(db_name, ports, session, original)
            for label, (session, original) in admitted.items()
        }

        # Even the old→old red run should exercise controls after the startup deletion.
        report["stage"] = "new-cookies"
        fresh = {actor.label: login(second_port, actor, password) for actor in ACTORS}
        checks["newLogins"] = {
            label: compare_session(db_name, ports, session, row(db_name, session))
            for label, session in fresh.items()
        }
        report["stage"] = "expiry-and-revocation"
        checks["targetedExpiry"] = audit_expiry(db_name, ports, password, fresh["employee"])
        checks["crossNodeLogout"] = audit_logout(db_name, ports, password, fresh["employee"])
        checks["crossNodeAccountDisable"] = audit_disable(
            db_name, ports, password, fresh["admin"], fresh["employee"]
        )
        report["stage"] = "complete"
        report["passed"] = (
            checks["oldNodeRemainedOnline"]["passed"]
            and all(x["passed"] for group in ("existingLogins", "newLogins")
                    for x in checks[group].values())
            and checks["targetedExpiry"]["passed"] and checks["crossNodeLogout"]["passed"]
            and checks["crossNodeAccountDisable"]["passed"]
        )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--first-jar", type=Path, required=True)
    parser.add_argument("--second-jar", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True, help="new directory under temp/")
    parser.add_argument("--label", default="session-rollout")
    args = parser.parse_args()
    for name in ("first_jar", "second_jar"):
        jar = getattr(args, name).resolve()
        if not jar.is_file():
            parser.error(f"{name.replace('_', '-')} does not point to an existing JAR")
        setattr(args, name, jar)
    args.output = args.output.resolve()
    if args.output.exists() or not args.output.is_relative_to(ROOT / "temp"):
        parser.error("Choose a new output directory under this checkout's temp/ directory")
    args.output.mkdir(parents=True)
    with args.first_jar.open("rb") as first, args.second_jar.open("rb") as second:
        report = {
            "label": args.label, "passed": False, "checks": {},
            "firstJarSha256": hashlib.file_digest(first, "sha256").hexdigest(),
            "secondJarSha256": hashlib.file_digest(second, "sha256").hexdigest(),
        }
    try:
        scenario(args, report)
    except FixtureFailure as error:
        report["setupFailure"] = str(error)
    except Exception as error:  # noqa: BLE001 - Redact exceptions at the evidence boundary.
        # Do not serialize HTTP bodies, password-bearing requests, or raw database output.
        report["setupFailure"] = type(error).__name__
        frame = error.__traceback__
        while frame and frame.tb_next:
            frame = frame.tb_next
        if frame and Path(frame.tb_frame.f_code.co_filename).resolve() == Path(__file__).resolve():
            report["setupFailureSite"] = {
                "function": frame.tb_frame.f_code.co_name, "line": frame.tb_lineno,
            }
    finally:
        (args.output / "report.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
    print(f"{'PASS' if report['passed'] else 'FAIL'} - see {args.output / 'report.json'}")
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
