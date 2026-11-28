"""Runtime 专属 .env 白名单加载（IDE 运行支持）。

脚本（start-dev.ps1）启动时已把 .env 注入进程环境；IDE（PyCharm 等）直接
运行 uvicorn 时不加载 .env，导致 AGENT_RUNTIME_DATABASE_URL / MODEL_GATEWAY_*
等配置缺失。本模块在 main.py 启动早期补加载，保证两种启动方式行为一致：
- 已存在的环境变量（脚本注入或 IDE 手动配置）优先，不覆盖；
- 缺失的键只从 agent-runtime/.env 补全，不读取含迁移凭据的项目根 .env。
"""

from __future__ import annotations

import os
from pathlib import Path

# IDE 只加载 Runtime 自己的配置文件；脚本启动已在父进程分离环境。
_PROJECT_ROOT = Path(__file__).resolve().parents[2]
_DEFAULT_ENV_FILE = _PROJECT_ROOT / "agent-runtime" / ".env"

RUNTIME_ENV_KEYS = frozenset({
    "AGENT_RUNTIME_DATABASE_URL", "AGENT_RUNTIME_PORT",
    "DEEPSEEK_API_KEY", "MODEL_GATEWAY_API_KEY", "MODEL_GATEWAY_BASE_URL",
    "MODEL_GATEWAY_MODEL",
    "P017_MODEL_CATALOG_PATH", "P017_STAFF_TOOL_CATALOG_PATH", "P017_UNIFIED_GATEWAY_ENABLED",
    "P017_DISPATCH_ADVICE_ENABLED", "P017_GATEWAY_RELEASE", "P017_DEPLOYMENT_PROOF_KEY",
    "P017_CHAT_ESTIMATE_CNY_PER_MTOKENS",
    "REPAIR_VISION_ENABLED",
    "SERVICE_AUTH_KEY_ACTIVE", "SERVICE_AUTH_KEY_PREVIOUS", "JAVA_TOOL_API_BASE_URL",
})

def remove_privileged_env() -> None:
    """Defence in depth for IDE launches; the launcher also filters before spawning."""
    for key in list(os.environ):
        upper = key.upper()
        if (upper.startswith(("POSTGRES_", "PG", "MINIO_"))
                or upper in {"AGENT_RUNTIME_MIGRATION_DATABASE_URL",
                             "AGENT_RUNTIME_DATABASE_ROLE"}):
            os.environ.pop(key, None)



def load_project_env(env_file: Path | None = None) -> None:
    """把 .env 中缺失的键注入 os.environ。

    Args:
        env_file: .env 文件路径；默认 agent-runtime/.env。不存在时静默跳过。
    """
    remove_privileged_env()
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
        if key not in RUNTIME_ENV_KEYS or key in os.environ:
            continue
        os.environ[key] = value.strip().strip('"').strip("'")
