"""serviceAuth Nonce 去重存储（最小实现）。

ADR-013：Nonce 去重表保留 ≥10 分钟，重复即拒绝。
M1 为单进程内存实现（dict + 惰性清理），进程重启丢失可接受；多实例部署时
在 M4 评估共享存储。
"""

from __future__ import annotations

import time
from threading import Lock

RETENTION_SECONDS = 600  # 10 分钟，契约下限（≥10 分钟）


class NonceStore:
    """进程内 Nonce 去重表。"""

    def __init__(self, retention_seconds: int = RETENTION_SECONDS) -> None:
        self._retention_seconds = retention_seconds
        self._seen: dict[str, int] = {}
        self._lock = Lock()

    def check_and_register(self, nonce: str) -> bool:
        """登记 Nonce；重复或已过保留期则返回 False，首次见返回 True。"""
        now = int(time.time())
        with self._lock:
            self._evict(now)
            if nonce in self._seen:
                return False
            self._seen[nonce] = now
            return True

    def _evict(self, now: int) -> None:
        cutoff = now - self._retention_seconds
        expired = [n for n, ts in self._seen.items() if ts < cutoff]
        for n in expired:
            del self._seen[n]

    def __len__(self) -> int:
        with self._lock:
            return len(self._seen)
