"""Create a standalone internal ZIP from explicitly selected, credential-free artifacts."""

import argparse
import hashlib
import json
import tempfile
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
TOP = "P017-客服派单盲测"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--web-dist", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    out = args.output.resolve()
    if out.exists():
        parser.error("Choose a new ZIP name to preserve earlier packages.")
    out.parent.mkdir(parents=True, exist_ok=True)
    files = {}

    def add(name, path):
        if not path.is_file() or path.is_symlink() or name in files:
            raise ValueError(f"Missing or duplicate artifact: {name}")
        files[name] = path

    for f in ["run.py", "measure.mjs", "handoff.mjs", "participant.py"]:
        add("tests/dispatch_benchmark/" + f, HERE / f)
    add("先读.md", HERE / "PARTICIPANT.md")
    add("apps/server/target/server-0.1.0-SNAPSHOT.jar", args.jar)
    add("config/model_catalog.json", ROOT / "config/model_catalog.json")
    for f in ["pyproject.toml", "uv.lock"]:
        add("agent-runtime/" + f, ROOT / "agent-runtime" / f)
    for f in (ROOT / "agent-runtime/src").rglob("*"):
        if (
            f.is_file()
            and f.suffix in {".py", ".md", ".txt", ".j2", ".yaml", ".yml", ".json"}
            and "__pycache__" not in f.parts
        ):
            add(f.relative_to(ROOT).as_posix(), f)
    for f in (ROOT / "infra/compose/pg-init").glob("*.sql"):
        add(f.relative_to(ROOT).as_posix(), f)
    for f in args.web_dist.rglob("*"):
        if f.is_file() and f.suffix.lower() in {
            ".html",
            ".js",
            ".css",
            ".svg",
            ".png",
            ".jpg",
            ".webp",
            ".ico",
            ".woff",
            ".woff2",
            ".ttf",
        }:
            add("apps/web/dist/" + f.relative_to(args.web_dist).as_posix(), f)
    for package in ["@playwright/test", "playwright", "playwright-core"]:
        package_dir = ROOT / "node_modules" / package
        for f in package_dir.rglob("*"):
            hidden = any(
                part.startswith(".") for part in f.relative_to(package_dir).parts
            )
            if (
                f.is_file()
                and not f.is_symlink()
                and not hidden
                and not f.name.endswith(".map")
            ):
                add(f.relative_to(ROOT).as_posix(), f)
    if "apps/web/dist/index.html" not in files:
        raise ValueError("Missing built Web index")
    manifest = {}
    with tempfile.NamedTemporaryFile(
        dir=out.parent, prefix=out.stem + "-", suffix=".partial", delete=False
    ) as staged:
        temp = Path(staged.name)
    try:
        with ZipFile(temp, "w", ZIP_DEFLATED, compresslevel=5) as z:
            for name, f in sorted(files.items()):
                b = f.read_bytes()
                z.writestr(f"{TOP}/{name}", b)
                manifest[name] = hashlib.sha256(b).hexdigest()
            for name, flags in [
                ("启动真人测试.cmd", "--human"),
                ("自动检查测试包.cmd", "--check-human-package --participant 1"),
            ]:
                command = (
                    '@echo off\r\nchcp 65001 >nul\r\npushd "%~dp0"\r\n'
                    "where uv >nul 2>nul || (echo Install uv and see the included README first. & pause & exit /b 1)\r\n"
                    f'uv run --project "agent-runtime" --no-dev --locked --python 3.13 python -X utf8 "tests/dispatch_benchmark/participant.py" {flags}\r\n'
                    'set "STUDY_EXIT=%ERRORLEVEL%"\r\npopd\r\npause\r\nexit /b %STUDY_EXIT%\r\n'
                )
                z.writestr(f"{TOP}/{name}", command)
                manifest[name] = hashlib.sha256(command.encode("utf8")).hexdigest()
            z.writestr(
                f"{TOP}/package-manifest.json",
                json.dumps({"artifacts": manifest}, indent=2),
            )
        with ZipFile(temp) as z:
            if z.testzip() is not None or any(
                hashlib.sha256(z.read(f"{TOP}/{n}")).hexdigest() != digest
                for n, digest in manifest.items()
            ):
                raise ValueError("ZIP content verification failed")
        temp.replace(out)
    except Exception:
        if temp.exists():
            temp.unlink()
        raise
    print(
        f"{out}: {len(manifest)} verified files; {out.stat().st_size:,} bytes; sha256={hashlib.sha256(out.read_bytes()).hexdigest()}"
    )


if __name__ == "__main__":
    main()
