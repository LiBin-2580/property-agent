"""python -m agent_eval.runner 入口。

兜底 sys.path 确保从仓库任意目录可运行（agent-runtime/src 和 agent-runtime/tests）。
"""

from __future__ import annotations

import sys
from pathlib import Path

# 兜底：把 agent-runtime/src 和 agent-runtime/tests 加入 sys.path
_eval_dir = Path(__file__).resolve().parent  # tests/agent-eval/
_tests_dir = _eval_dir.parent  # tests/ (仓库根)
_repo_root = _tests_dir.parent  # 仓库根
_src_dir = _repo_root / "agent-runtime" / "src"

if str(_src_dir) not in sys.path:
    sys.path.insert(0, str(_src_dir))
if str(_tests_dir) not in sys.path:
    sys.path.insert(0, str(_tests_dir))

from .runner import main  # noqa: E402

main()
