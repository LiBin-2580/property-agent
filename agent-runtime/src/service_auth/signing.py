"""serviceAuth 请求签名器（ADR-013 / API Contract securitySchemes.serviceAuth）。

请求方（Java → Agent Runtime 或 Agent Runtime → Java）用共享对称密钥构造请求头：
X-Service-Id、X-Timestamp（Unix 秒）、X-Nonce（UUID）、X-Body-Hash（SHA-256 hex）、
Authorization（HMAC-SHA256 裸 hex）。
"""

from __future__ import annotations

import hashlib
import hmac
import time
import uuid

SIGNATURE_STRING_TEMPLATE = "{method}\n{path}\n{timestamp}\n{nonce}\n{body_hash}"


def sha256_hex(data: bytes) -> str:
    """计算 SHA-256(data) 十六进制。"""
    return hashlib.sha256(data).hexdigest()


def sign_headers(
    method: str,
    path: str,
    body: bytes,
    service_id: str,
    secret: str,
    *,
    timestamp: int | None = None,
    nonce: str | None = None,
) -> dict[str, str]:
    """构造一次内部请求的 serviceAuth 请求头。

    参数：
        method: HTTP 方法（大写，如 GET/POST）。
        path: 请求路径（不含查询串）。
        body: 请求体字节（空请求传 b""）。
        service_id: 服务标识（java-api / agent-runtime）。
        secret: 共享对称密钥（HMAC 密钥）。
        timestamp: Unix 秒，缺省当前时间。
        nonce: UUID 字符串，缺省新生成。
    """
    ts = int(time.time()) if timestamp is None else timestamp
    nonce_value = nonce or str(uuid.uuid4())
    body_hash = sha256_hex(body)
    signature_string = SIGNATURE_STRING_TEMPLATE.format(
        method=method.upper(),
        path=path,
        timestamp=ts,
        nonce=nonce_value,
        body_hash=body_hash,
    )
    signature = hmac.new(
        secret.encode("utf-8"),
        signature_string.encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return {
        "X-Service-Id": service_id,
        "X-Timestamp": str(ts),
        "X-Nonce": nonce_value,
        "X-Body-Hash": body_hash,
        "Authorization": signature,
    }
