"""Entry used by the standalone internal study package. Never accepts a real service URL."""

import argparse
import hashlib
import json
import shutil
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    kind = parser.add_mutually_exclusive_group(required=True)
    kind.add_argument("--human", action="store_true")
    kind.add_argument("--check-human-package", action="store_true")
    parser.add_argument(
        "--participant", type=int, choices=range(1, 100), metavar="1..99"
    )
    args = parser.parse_args()
    number = args.participant
    if number is None:
        raw = input("请输入协调人给的匿名序号（1–99）：").strip()
        if not raw.isascii() or not raw.isdecimal() or not 1 <= int(raw) <= 99:
            parser.error("匿名序号只能是 1 至 99 的整数。")
        number = int(raw)
    for tool in ["node", "java", "docker"]:
        if not shutil.which(tool):
            raise SystemExit(f"未找到 {tool}。请按随包说明安装，再重新启动。")
    manifest = json.loads((ROOT / "package-manifest.json").read_text("utf8"))
    for name, expected in manifest["artifacts"].items():
        actual = hashlib.sha256((ROOT / name).read_bytes()).hexdigest()
        if actual != expected:
            raise SystemExit(f"文件校验失败：{name}。请重新解压原测试包。")
    if subprocess.run(
        ["docker", "info"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        check=False,
    ).returncode:
        raise SystemExit("Docker 引擎没有运行。请启动 Docker Desktop 后重试。")
    if subprocess.run(
        ["docker", "image", "inspect", "postgres:18.4"],
        capture_output=True,
        check=False,
    ).returncode:
        subprocess.run(["docker", "pull", "postgres:18.4"], check=True)
    # Playwright verifies its pinned Chromium revision and reuses its local cache.
    subprocess.run(
        ["node", str(ROOT / "node_modules/playwright/cli.js"), "install", "chromium"],
        cwd=ROOT,
        check=True,
    )
    mode = "package-smoke" if args.check_human_package else "human"
    output = (
        ROOT
        / "results"
        / f"{mode}-{number:02}-{datetime.now(UTC):%Y%m%d-%H%M%S}"
        / "results.json"
    )
    print(f"报告将写入 {output}。首次启动临时数据库和服务可能需约一分钟。", flush=True)
    subprocess.run(
        [
            sys.executable,
            str(Path(__file__).with_name("run.py")),
            "--check-human-package" if args.check_human_package else "--human",
            "--participant",
            str(number),
            "--output",
            str(output),
        ],
        cwd=ROOT,
        check=True,
    )


if __name__ == "__main__":
    main()
