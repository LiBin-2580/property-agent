"""serviceAuth 验签逻辑（ADR-013）。

校验顺序：缺头 → 时间窗口（±5 分钟）→ Nonce 去重 → Body-Hash 一致 →
HMAC 双密钥比对（ACTIVE 必填，PREVIOUS 可选用于 24 小时轮换宽限期）。
失败原因分类返回，供依赖层映射统一 401 语义。
"""

from __future__ import annotations

import hashlib
import hmac
import time
from dataclasses import dataclass

from service_auth.nonce_store import NonceStore
from service_auth.signing import SIGNATURE_STRING_TEMPLATE, sign_headers

MAX_CLOCK_SKEW_SECONDS = 300  # 时间窗口 ±5 分钟（契约）
TRUSTED_SERVICE_IDS = ("java-api", "agent-runtime")


@dataclass(frozen=True, slots=True)
class VerifiedServiceRequest:
    service_id: str
    timestamp: int
    nonce: str


class ServiceAuthError(Exception):
    """serviceAuth 认证失败，携带不泄露内部细节的分类原因。"""

    def __init__(self, reason: str) -> None:
        self.reason = reason
        super().__init__(reason)


class ServiceAuthVerifier:
    """校验内部请求的 HMAC 签名。"""

    def __init__(
        self,
        active_secret: str,
        *,
        previous_secret: str | None = None,
        trusted_service_ids: tuple[str, ...] = TRUSTED_SERVICE_IDS,
        max_clock_skew: int = MAX_CLOCK_SKEW_SECONDS,
        nonce_store: NonceStore | None = None,
    ) -> None:
        self._active_secret = active_secret
        self._previous_secret = previous_secret
        self._trusted_service_ids = trusted_service_ids
        self._max_clock_skew = max_clock_skew
        self._nonce_store = nonce_store or NonceStore()

    def verify(
        self,
        *,
        method: str,
        path: str,
        body: bytes,
        headers: dict[str, str],
    ) -> VerifiedServiceRequest:
        """校验请求头；失败抛 ServiceAuthError（reason 仅为日志分类，不返回给客户端）。

        HTTP 头名大小写不敏感（RFC 9110），验签统一按小写 key 查找。
        """
        lowered = {k.lower(): v for k, v in headers.items()}
        service_id = lowered.get("x-service-id", "")
        timestamp_raw = lowered.get("x-timestamp", "")
        nonce = lowered.get("x-nonce", "")
        body_hash = lowered.get("x-body-hash", "")
        signature = lowered.get("authorization", "")

        if service_id not in self._trusted_service_ids:
            raise ServiceAuthError("untrusted_service_id")
        if not nonce:
            raise ServiceAuthError("missing_nonce")
        try:
            timestamp = int(timestamp_raw)
        except ValueError as exc:
            raise ServiceAuthError("invalid_timestamp") from exc

        now = int(time.time())
        if abs(now - timestamp) > self._max_clock_skew:
            raise ServiceAuthError("clock_skew_exceeded")

        if not self._nonce_store.check_and_register(nonce):
            raise ServiceAuthError("duplicate_nonce")

        expected_body_hash = hashlib.sha256(body).hexdigest()
        if body_hash != expected_body_hash:
            raise ServiceAuthError("body_hash_mismatch")

        signature_string = SIGNATURE_STRING_TEMPLATE.format(
            method=method.upper(),
            path=path,
            timestamp=timestamp,
            nonce=nonce,
            body_hash=body_hash,
        )
        if not self._matches_any_secret(signature_string, signature):
            raise ServiceAuthError("signature_mismatch")
        return VerifiedServiceRequest(service_id=service_id, timestamp=timestamp, nonce=nonce)

    def sign_response(self, request: VerifiedServiceRequest, path: str, body: bytes) -> str:
        return sign_headers(
            "RESPONSE", path, body, "agent-runtime", self._active_secret,
            timestamp=request.timestamp, nonce=request.nonce,
        )["Authorization"]

    def _matches_any_secret(self, signature_string: str, provided: str) -> bool:
        candidates = [self._active_secret]
        if self._previous_secret:
            candidates.append(self._previous_secret)
        return any(
            hmac.compare_digest(
                hmac.new(
                    secret.encode("utf-8"),
                    signature_string.encode("utf-8"),
                    hashlib.sha256,
                ).hexdigest(),
                provided,
            )
            for secret in candidates
        )
