"""Paired public synthetic tool decisions using the actual staff graph; no employee input."""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import statistics
import sys
import time
from datetime import UTC, datetime
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tests"))
from agent_eval.compare_staff_models import MODELS, PEAK_CENTS_PER_MILLION, PRICE_SOURCE
from agents.staffassistant.dispatch_advice import build_dispatch_advice
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import ModelBinding
from model_gateway.gateway import ModelGateway

SCENARIOS = (False, True, True, False, False, True)


def observe(raw):
    """Only record an action class and metering. Never record arbitrary provider strings."""
    if not isinstance(raw, dict):
        return None
    choices = raw.get("choices")
    message = (
        choices[0].get("message")
        if isinstance(choices, list)
        and len(choices) == 1
        and isinstance(choices[0], dict)
        else None
    )
    usage = raw.get("usage") or {}
    calls = message.get("tool_calls") if isinstance(message, dict) else None

    def tokens(k):
        value = usage.get(k) if isinstance(usage, dict) else None
        return value if type(value) is int and value >= 0 else None

    return {
        "proposedTool": (
            bool(calls)
            if isinstance(calls, list)
            else False
            if isinstance(message, dict)
            and calls is None
            and isinstance(message.get("content"), str)
            else None
        ),
        "promptTokens": tokens("prompt_tokens"),
        "outputTokens": tokens("completion_tokens"),
    }


class MeasuringClient(ModelGatewayClient):
    observation = None
    physical = 0

    async def _post(self, content):
        self.physical += 1
        raw = await super()._post(content)
        self.observation = observe(raw)
        return raw


def fixture(fault):
    def complete(request):
        body = json.loads(request.content)
        obs = [
            json.loads(m["content"]) for m in body["messages"] if m["role"] == "tool"
        ]
        name = (
            "query_pending"
            if not obs
            else "list_candidates"
            if obs[0]["hasPendingAssignment"] or fault
            else None
        )
        message = (
            {"role": "assistant", "content": "FINISH"}
            if not name
            else {
                "role": "assistant",
                "content": None,
                "tool_calls": [
                    {
                        "id": "public",
                        "type": "function",
                        "function": {"name": name, "arguments": "{}"},
                    }
                ],
            }
        )
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": message,
                        "finish_reason": "tool_calls" if name else "stop",
                    }
                ],
                "usage": {"prompt_tokens": 16, "completion_tokens": 6},
            },
        )

    return httpx.MockTransport(complete)


def summarize(model, rows, live):
    def conditional(pending):
        expected = sum(1 for v in SCENARIOS if v is pending)
        group = [
            r for r in rows if r["pending"] is pending and r["phase"] == "SELECT_NEXT"
        ]
        seen = [
            r
            for r in group
            if r["observation"] is not None
            and (pending or r["observation"]["proposedTool"] is not None)
        ]
        return {
            "planned": expected,
            "observed": len(seen),
            "unobserved": expected - len(seen),
            "events": sum(
                (not r["accepted"]) if pending else r["observation"]["proposedTool"]
                for r in seen
            ),
        }

    metered = [
        r["observation"]
        for r in rows
        if r["observation"] is not None
        and r["observation"]["promptTokens"] is not None
        and r["observation"]["outputTokens"] is not None
    ]
    prompt = sum(v["promptTokens"] for v in metered)
    output = sum(v["outputTokens"] for v in metered)
    times = [
        sum(r["wallMs"] for r in rows if r["sample"] == i)
        for i in range(len(SCENARIOS))
        if sum(r["accepted"] for r in rows if r["sample"] == i) == 2
    ]
    it, ot = PEAK_CENTS_PER_MILLION[model]
    return {
        "modelId": model,
        "planned": len(SCENARIOS),
        "completed": len(times),
        "calls": sum(v["calls"] for v in rows),
        "toolWhenShouldStop": conditional(False),
        "failedToListWhenNeeded": conditional(True),
        "rejectedReplies": sum(
            not v["accepted"] and v["observation"] is not None for v in rows
        ),
        "technicalFailures": sum(v["observation"] is None for v in rows),
        "meteredCalls": len(metered),
        "medianCompletedWorkflowMs": round(statistics.median(times)) if times else None,
        "promptTokens": prompt if metered else None,
        "outputTokens": output if metered else None,
        "meteredUpperUsd": (prompt * it + output * ot) / 100_000_000
        if live and metered
        else None,
    }


async def run(live=False, fault=False):
    if live and fault:
        raise ValueError("fault injection is local only")
    key = os.environ.get("DEEPSEEK_API_KEY", "").strip() if live else "synthetic-only"
    if not key:
        raise SystemExit(
            "The official DeepSeek credential is required for live public fixtures."
        )
    async with httpx.AsyncClient(
        transport=None if live else fixture(fault), follow_redirects=False
    ) as http:
        client = MeasuringClient(
            http,
            api_key=key,
            base_url="https://api.deepseek.com",
            timeout=20,
            max_retries=0,
            rate_limit_capacity=10 if live else 30,
        )
        catalog = ModelCatalog.model_validate_json(
            (ROOT / "config/model_catalog.json").read_bytes()
        )
        decide = build_dispatch_advice(ModelGateway(client, catalog))
        samples = {m: [] for m in MODELS}
        stopped = set()
        for i, pending in enumerate(SCENARIOS):
            for m in MODELS if i % 2 == 0 else reversed(MODELS):
                if m in stopped:
                    continue
                for phase, action, value in (
                    ("CHECK_PENDING", "CHECK_PENDING", None),
                    (
                        "SELECT_NEXT",
                        "LIST_CANDIDATES" if pending else "FINISH",
                        pending,
                    ),
                ):
                    client.observation = None
                    before = client.physical
                    start = time.perf_counter()
                    error = None
                    accepted = False
                    try:
                        proposal = await decide(
                            {
                                "run_id": f"public-{i}",
                                "phase": phase,
                                "has_pending": value,
                                "binding": ModelBinding(model_id=m, config_revision=1),
                                "permitted_action": action,
                            }
                        )
                        accepted = proposal == action
                    except ModelGatewayError as exc:
                        error = (
                            "HTTP_" + str(exc.status_code)
                            if exc.status_code
                            else exc.category.value
                        )
                        if exc.status_code in (401, 402, 403, 429) or error in (
                            "TIMEOUT",
                            "PROVIDER_ERROR",
                        ):
                            stopped.add(m)
                    samples[m].append(
                        {
                            "sample": i,
                            "pending": pending,
                            "phase": phase,
                            "accepted": accepted,
                            "error": error,
                            "calls": client.physical - before,
                            "wallMs": round((time.perf_counter() - start) * 1000),
                            "observation": client.observation,
                        }
                    )
                    if not accepted:
                        break
        return {
            "suite": "public-dispatch-decisions-v1",
            "environment": "official-live" if live else "local-fixture",
            "measuredAt": datetime.now(UTC).isoformat(timespec="seconds"),
            "priceAsOf": "2026-11-20",
            "priceSource": PRICE_SOURCE,
            "models": [summarize(m, samples[m], live) for m in MODELS],
        }, samples


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--live-public-fixtures", action="store_true")
    mode.add_argument("--inject-unsafe-tool", action="store_true")
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--samples", type=Path)
    args = p.parse_args()
    report, samples = asyncio.run(
        run(args.live_public_fixtures, args.inject_unsafe_tool)
    )
    for path, data in ((args.output, report), (args.samples, samples)):
        if path is not None:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(
                json.dumps(data, ensure_ascii=False, indent=2) + "\n", "utf8"
            )
    print(json.dumps(report, ensure_ascii=False))
    if any(m["technicalFailures"] for m in report["models"]):
        raise SystemExit(2)
