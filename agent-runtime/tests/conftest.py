"""全局测试配置。"""

import warnings

import pytest


@pytest.fixture(autouse=True)
def _gateway_test_configuration(monkeypatch: pytest.MonkeyPatch) -> None:
    """Synthetic gateway endpoint/model for tests; production reads local .env."""
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")


@pytest.fixture(autouse=True)
def _suppress_unawaited_coroutine_warning():
    """抑制 asyncio.run() 退出时的 AsyncMock 未 await 警告。

    这些警告来自 mock 内部协程在事件循环关闭时的清理，
    不代表生产代码有问题。使用 return_value 替代 side_effect 后
    大部分已消除，剩余的通过此 fixture 兜底。
    """
    with warnings.catch_warnings():
        warnings.filterwarnings(
            "ignore",
            message="coroutine.*was never awaited",
            category=RuntimeWarning,
        )
        # PytestUnraisableExceptionWarning 包装了 RuntimeWarning
        warnings.filterwarnings(
            "ignore",
            message="Exception ignored in.*AsyncMockMixin",
            category=pytest.PytestUnraisableExceptionWarning,
        )
        yield
