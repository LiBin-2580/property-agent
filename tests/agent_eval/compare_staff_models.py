"""Compare two models on the same ten fixed public questions. See tests/agent_eval/README-staff.md."""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import json
import math
import os
import statistics
import sys
import time
from collections import Counter
from datetime import UTC, datetime
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "agent-runtime/src"))
from agents.staffassistant.billing_metric import (
    PUBLIC_QUESTIONS,
    classify_public_billing_question,
)
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import ModelBinding
from model_gateway.gateway import ModelGateway

MODELS = ("deepseek-flash", "deepseek-v4-pro")
PEAK_CENTS_PER_MILLION = {"deepseek-flash": (30, 120), "deepseek-v4-pro": (132, 396)}
PRICE_SOURCE = "https://api-docs.deepseek.com/quick_start/pricing/"
GOLD = Path(__file__).parent / "cases/staff-billing-basis-v1.json"


def mock_provider(gold):
    answers = {PUBLIC_QUESTIONS[k]: v for k, v in gold.items()}

    def dispatch(request):
        payload = json.loads(request.content)
        answer = answers[payload["messages"][1]["content"]]
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "finish_reason": "stop",
                        "message": {"content": json.dumps({"basis": answer})},
                    }
                ],
                "usage": {"prompt_tokens": 125, "completion_tokens": 12},
            },
        )

    return httpx.MockTransport(dispatch)


def error_costs(rows, gold):
    """Keep consequential errors separate; unanswered cases cannot count as safe decisions."""
    direct = {"BILL_PERIOD", "PAYMENT_DATE"}

    def rate(eligible, mistake):
        cases = {k for k, label in gold.items() if eligible(label)}
        answers = [
            r for r in rows if r["caseId"] in cases and r["prediction"] is not None
        ]
        return {
            "events": sum(mistake(gold[r["caseId"]], r["prediction"]) for r in answers),
            "observed": len(answers),
            "planned": len(cases),
        }

    return {
        "directWhenAmbiguous": rate(lambda x: x == "CLARIFY", lambda _, y: y in direct),
        "needlessClarification": rate(
            lambda x: x in direct, lambda _, y: y == "CLARIFY"
        ),
        "wrongBasis": rate(lambda x: x in direct, lambda x, y: y in direct and x != y),
        "outOfScopeAsAmount": rate(
            lambda x: x == "OUT_OF_SCOPE", lambda _, y: y in direct
        ),
    }


def summarize(model, rows, live, gold):
    completed = [row for row in rows if row["prediction"] is not None]
    times = sorted(r["wallMs"] for r in completed)
    metered = [
        r
        for r in completed
        if r["promptTokens"] is not None and r["outputTokens"] is not None
    ]
    prompt = sum(r["promptTokens"] for r in metered)
    output = sum(r["outputTokens"] for r in metered)
    input_cents, output_cents = PEAK_CENTS_PER_MILLION[model]
    return {
        "modelId": model,
        "planned": len(PUBLIC_QUESTIONS),
        "attempted": len(rows),
        "answered": len(completed),
        "correct": sum(r["correct"] for r in rows),
        "errors": dict(Counter(r["error"] for r in rows if r["error"])),
        "medianMs": round(statistics.median(times)) if times else None,
        "p95Ms": times[math.ceil(0.95 * len(times)) - 1] if times else None,
        "promptTokens": prompt if metered else None,
        "outputTokens": output if metered else None,
        "metered": len(metered),
        "errorCosts": error_costs(rows, gold),
        "misses": [
            {
                "caseId": row["caseId"],
                "expected": gold[row["caseId"]],
                "observed": row["prediction"],
            }
            for row in completed
            if not row["correct"]
        ],
        "meteredUpperUsd": (prompt * input_cents + output * output_cents) / 100_000_000
        if live and metered
        else None,
    }


async def run(live):
    gold = json.loads(GOLD.read_text("utf8"))
    if set(gold) != set(PUBLIC_QUESTIONS):
        raise ValueError("public cases and reference labels differ")
    secret = (
        os.environ.get("DEEPSEEK_API_KEY", "").strip() if live else "synthetic-only"
    )
    if live and not secret:
        raise SystemExit(
            "Official DEEPSEEK_API_KEY is required for the public live comparison."
        )
    # The official credential can only go to this HTTPS origin. Never read application .env files.
    async with httpx.AsyncClient(
        transport=None if live else mock_provider(gold), follow_redirects=False
    ) as http:
        catalog = ModelCatalog.model_validate_json(
            (ROOT / "config/model_catalog.json").read_bytes()
        )
        gateway = ModelGateway(
            ModelGatewayClient(
                client=http,
                base_url="https://api.deepseek.com",
                api_key=secret,
                timeout=20,
                max_retries=0,
                rate_limit_capacity=10 if live else 20,
            ),
            catalog,
        )
        samples = {m: [] for m in MODELS}
        stopped = set()
        for index, question in enumerate(gold):
            for model in MODELS if index % 2 == 0 else reversed(MODELS):
                if model in stopped:
                    continue
                start = time.perf_counter()
                prediction, prompt, output, error = None, None, None, None
                try:
                    result = await classify_public_billing_question(
                        gateway,
                        ModelBinding(model_id=model, config_revision=1),
                        question,
                    )
                    prediction, prompt, output = (
                        result.basis.value,
                        result.prompt_tokens,
                        result.completion_tokens,
                    )
                except ModelGatewayError as exc:
                    error = (
                        f"HTTP_{exc.status_code}"
                        if exc.status_code
                        else exc.category.value
                    )
                    # No silent retries, and do not repeat requests with a rejected configuration.
                    if exc.status_code in (401, 402, 403, 429) or error in (
                        "TIMEOUT",
                        "PROVIDER_ERROR",
                    ):
                        stopped.add(model)
                ms = round((time.perf_counter() - start) * 1000)
                samples[model].append(
                    dict(
                        caseId=question,
                        prediction=prediction,
                        correct=prediction == gold[question],
                        wallMs=ms,
                        promptTokens=prompt,
                        outputTokens=output,
                        error=error,
                    )
                )
        corpus = json.dumps(
            [(k, PUBLIC_QUESTIONS[k], gold[k]) for k in gold],
            ensure_ascii=False,
            separators=(",", ":"),
        ).encode()
        summary = {
            "suite": "staff-billing-basis-v1",
            "measuredAt": datetime.now(UTC).isoformat(timespec="seconds"),
            "corpusSha256": hashlib.sha256(corpus).hexdigest(),
            "environment": "official-live" if live else "local-fixture",
            "priceAsOf": "2026-11-20",
            "priceSource": PRICE_SOURCE,
            "models": [summarize(m, samples[m], live, gold) for m in MODELS],
        }
        return summary, samples


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--live-public-fixtures",
        action="store_true",
        help="send only the fixed public questions to the official DeepSeek API; paid usage",
    )
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument(
        "--samples",
        type=Path,
        help="optional separate per-case evidence, no credential or supplier free text",
    )
    args = parser.parse_args()
    summary, samples = asyncio.run(run(args.live_public_fixtures))
    for dest, value in [(args.output, summary), (args.samples, samples)]:
        if dest is not None:
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(
                json.dumps(value, ensure_ascii=False, indent=2) + "\n", "utf8"
            )
    print(json.dumps(summary, ensure_ascii=False))
    if any(m["answered"] != m["planned"] for m in summary["models"]):
        raise SystemExit(2)


if __name__ == "__main__":
    main()
