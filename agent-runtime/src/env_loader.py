"""项目根 .env 加载（无第三方依赖，IDE 运行支持）。

脚本（start-dev.ps1）启动时已把 .env 注入进程环境；IDE（PyCharm 等）直接
运行 uvicorn 时不加载 .env，导致 AGENT_RUNTIME_DATABASE_URL / MODEL_GATEWAY_*
等配置缺失。本模块在 main.py 启动早期补加载，保证两种启动方式行为一致：
- 已存在的环境变量（脚本注入或 IDE 手动配置）优先，不覆盖；
- 缺失的键从项目根 .env 补全。
"""

from __future__ import annotations

import os
from pathlib import Path

# env_loader.py 位于 agent-runtime/src/，项目根为其上两级（项目二/.env）
_PROJECT_ROOT = Path(__file__).resolve().parents[2]
_DEFAULT_ENV_FILE = _PROJECT_ROOT / ".env"


def load_project_env(env_file: Path | None = None) -> None:
    """把 .env 中缺失的键注入 os.environ。

    Args:
        env_file: .env 文件路径；默认项目根 .env。不存在时静默跳过。
    """
    path = env_file or _DEFAULT_ENV_FILE
    if not path.is_file():
        return

    # utf-8-sig：兼容 Windows 编辑器可能写入的 BOM 头
    for raw_line in path.read_text(encoding="utf-8-sig").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        if not key or key in os.environ:
            continue
        os.environ[key] = value.strip().strip('"').strip("'")
