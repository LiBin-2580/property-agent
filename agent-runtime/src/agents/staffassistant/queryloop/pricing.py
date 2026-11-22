"""Optional deployment-owned estimates from actual provider token counters."""

import json
from dataclasses import dataclass
from decimal import ROUND_HALF_UP, Decimal

from agents.staffassistant.queryloop.contracts import MAX_ESTIMATED_COST_MICROS_CNY, unique_keys

PRICE_ENV = "P017_CHAT_ESTIMATE_CNY_PER_MTOKENS"


@dataclass(frozen=True, slots=True)
class TokenPrice:
    input: Decimal
    output: Decimal

    def estimate_micros(self, input_tokens: int | None, output_tokens: int | None) -> int | None:
        if input_tokens is None or output_tokens is None:
            return None
        # CNY/million tokens times token count gives micro-CNY directly.
        try:
            amount = self.input * input_tokens + self.output * output_tokens
            return (
                int(amount.to_integral_value(rounding=ROUND_HALF_UP))
                if 0 <= amount <= MAX_ESTIMATED_COST_MICROS_CNY else None
            )
        except ArithmeticError:
            return None


def _rate(value: object) -> Decimal:
    if type(value) is not int and not isinstance(value, Decimal):
        raise ValueError("Token prices must be JSON numbers")
    rate = Decimal(value)
    if not rate.is_finite() or not 0 <= rate <= MAX_ESTIMATED_COST_MICROS_CNY:
        raise ValueError("Token price out of range")
    return rate


def token_prices(raw: str, known_models: set[str]) -> dict[str, TokenPrice]:
    if not raw.strip():
        return {}
    if len(raw) > 8192:
        raise ValueError("Oversized token price configuration")
    source = json.loads(raw, object_pairs_hook=unique_keys, parse_float=Decimal)
    if not isinstance(source, dict) or not source.keys() <= known_models:
        raise ValueError("Token prices require registered model IDs")
    prices = {}
    for model_id, rates in source.items():
        if not isinstance(rates, dict) or rates.keys() != {"input", "output"}:
            raise ValueError("Token prices require input and output rates")
        prices[model_id] = TokenPrice(_rate(rates["input"]), _rate(rates["output"]))
    return prices
