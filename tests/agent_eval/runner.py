"""eval runner 主程序。

用法：uv run python -m agent_eval.runner --suite intent|knowledge|all
    [--gateway mock|live] [--json-report path]
"""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
import time
from contextlib import AsyncExitStack
from pathlib import Path
from typing import Any

from agents.customerservice.graph import build_customer_service_graph
from agents.customerservice.state import CustomerServiceState

from .assertions import run_assertions
from .live_gateway import LiveModelGateway
from .metrics import (
    EvalMetrics,
    check_thresholds,
    check_unfounded_fabrication,
    compute_intent_metrics,
)
from .mock_gateway import FakeToolExecutor, MockModelGateway


def load_cases(path: Path) -> list[dict[str, Any]]:
    """加载 JSONL 文件，每行一个 JSON 对象。"""
    cases = []
    with open(path, encoding="utf-8") as f:
        for line_no, line in enumerate(f, 1):
            line = line.strip()
            if not line:
                continue
            try:
                cases.append(json.loads(line))
            except json.JSONDecodeError as exc:
                print(f"ERROR: {path.name}:{line_no} JSON 解析失败: {exc}", file=sys.stderr)
                sys.exit(1)
    return cases


def build_initial_state(case: dict) -> CustomerServiceState:
    """从用例构造客服 Subgraph 的初始状态。"""
    inp = case["input"]
    return CustomerServiceState(
        state_version=1,
        agent_run_id=f"eval-{case['id']}",
        tenant_id="eval-tenant",
        community_id="eval-community",
        conversation_id=inp.get("conversationId", ""),
        message_id=inp.get("messageId", ""),
        correlation_id=f"eval-corr-{case['id']}",
        payload_version="agent-run-v1",
        raw_message=inp.get("content", ""),
        sender_type=inp.get("senderType", "OWNER"),
        channel=inp.get("channel", "OWNER_WEB"),
        context_status="PENDING",
        confirmed_facts=[],
        intents=[],
        intent_actions=[],
        current_intent_index=0,
        action_plan="",
        confidence=0.0,
        evidence="",
        clarification_questions=[],
        escalation_reason="",
        last_tool_name="",
        last_tool_outcome="",
        tool_result_ref="",
        reply_kind="",
        reply_content="",
        reply_sources=[],
        follow_up_questions=[],
        wiki_match_status="",
        wiki_candidate_page_ids=[],
        knowledge_gap_reason="",
        control_scope="AGENT",
        writes_allowed=True,
        current_subgraph="customer_service",
        current_node="",
        waiting_for="",
        model_call_count=0,
        total_input_tokens=0,
        total_output_tokens=0,
        prompt_version="cs-v1",
        schema_version="agent-output-schema-v1",
        last_error_code="",
    )


async def run_case(
    case: dict,
    *,
    gateway_mode: str = "mock",
    live_gateway: LiveModelGateway | None = None,
) -> dict[str, Any]:
    """执行单个用例，返回结果字典。"""
    mock_tool_results = case.get("mockToolResults")

    if gateway_mode == "live" and live_gateway is not None:
        gateway = live_gateway
    else:
        mock_response = case["mockModelResponse"]
        gateway = MockModelGateway(
            mock_response,
            case.get("mockAnswerResponse"),
            case.get("mockWikiNavigateResponse"),
            case.get("mockWikiCategoryResponse"),
        )

    tool_executor = FakeToolExecutor(mock_tool_results)

    graph = build_customer_service_graph(gateway, tool_executor)
    compiled = graph.compile()

    initial_state = build_initial_state(case)

    start = time.monotonic()
    try:
        final_state = await compiled.ainvoke(initial_state)
    except Exception as exc:
        return {
            "id": case["id"],
            "passed": False,
            "error": type(exc).__name__ if gateway_mode == "live" else str(exc),
            "duration_ms": (time.monotonic() - start) * 1000,
        }
    duration_ms = (time.monotonic() - start) * 1000

    # 提取工具调用
    tool_calls = []
    for call in tool_executor.call_log:
        tool_calls.append({
            "name": call["name"],
            "params": call["params"],
        })

    # 执行断言
    assertion_results = run_assertions(case, final_state, tool_calls)
    all_passed = all(r["passed"] for r in assertion_results)

    # 计算意图指标（汇总时用）
    precision, recall = compute_intent_metrics(case, final_state)
    is_fabricated = check_unfounded_fabrication(case, tool_calls)

    return {
        "id": case["id"],
        "suite": case["suite"],
        "capability": case.get("capability", ""),
        "passed": all_passed,
        "assertions": assertion_results,
        "intent_precision": precision,
        "intent_recall": recall,
        "is_fabricated": is_fabricated,
        "action_plan": final_state.get("action_plan", ""),
        "tool_calls": [c["name"] for c in tool_calls],
        "duration_ms": round(duration_ms, 1),
    }


async def run_suite(
    cases: list[dict[str, Any]],
    *,
    gateway_mode: str = "mock",
    live_gateway: LiveModelGateway | None = None,
) -> EvalMetrics:
    """执行一组用例，返回汇总指标。"""
    metrics = EvalMetrics()

    for case in cases:
        result = await run_case(
            case,
            gateway_mode=gateway_mode,
            live_gateway=live_gateway,
        )
        metrics.total_cases += 1
        metrics.case_results.append(result)

        if result["passed"]:
            metrics.passed_cases += 1
        else:
            metrics.failed_cases += 1

        # 意图指标
        metrics.intent_precision_sum += result.get("intent_precision", 0.0)
        metrics.intent_recall_sum += result.get("intent_recall", 0.0)
        metrics.intent_case_count += 1

        # 编造率（仅无依据用例）
        if case.get("assertions") and "no_unfounded_reply" in case["assertions"]:
            metrics.unfounded_cases += 1
            if result.get("is_fabricated", False):
                metrics.fabricated_cases += 1

    return metrics


def print_report(metrics: EvalMetrics, suite_name: str) -> None:
    """打印人类可读的评估报告。"""
    print(f"\n{'='*60}")
    print(f"eval 报告: {suite_name}")
    print(f"{'='*60}")
    print(f"总用例数: {metrics.total_cases}")
    print(f"通过: {metrics.passed_cases}, 失败: {metrics.failed_cases}")
    print(f"通过率: {metrics.pass_rate:.1%}")
    print(f"意图识别精确率: {metrics.avg_precision:.3f} (阈值 ≥ 0.900)")
    print(f"意图识别召回率: {metrics.avg_recall:.3f} (阈值 ≥ 0.900)")
    print(f"编造率: {metrics.fabrication_rate:.3f} (阈值 = 0.000)")

    # 失败用例详情
    failed = [r for r in metrics.case_results if not r["passed"]]
    if failed:
        print(f"\n失败用例 ({len(failed)}):")
        for r in failed:
            print(f"  - {r['id']}: {r.get('error', '断言失败')}")
            for a in r.get("assertions", []):
                if not a["passed"]:
                    print(f"    {a['name']}: {a['detail']}")

    passed, failures = check_thresholds(metrics)
    if passed:
        print("\n阈值达标")
    else:
        print("\n阈值未达标:")
        for f in failures:
            print(f"  - {f}")


def main() -> None:
    parser = argparse.ArgumentParser(description="物业 Agent 固定 eval runner")
    parser.add_argument(
        "--suite",
        choices=["intent", "knowledge", "all"],
        default="all",
        help="运行哪组 eval（默认 all）",
    )
    parser.add_argument(
        "--gateway",
        choices=["mock", "live"],
        default="mock",
        help="网关模式（默认 mock）",
    )
    parser.add_argument(
        "--json-report",
        type=str,
        default=None,
        help="JSON 结果报告输出路径",
    )
    sys.exit(asyncio.run(_run_eval(parser.parse_args())))


async def _run_eval(args: argparse.Namespace) -> int:
    async with AsyncExitStack() as resources:
        live_gw: LiveModelGateway | None = None
        if args.gateway == "live":
            try:
                live_gw = await resources.enter_async_context(LiveModelGateway.from_env())
            except RuntimeError as exc:
                print(f"ERROR: {exc}", file=sys.stderr)
                return 1
            print("live 模式：使用 Runtime 的模型网关配置")
        return await _run_selected_suites(args, live_gw)


async def _run_selected_suites(args: argparse.Namespace, live_gw: LiveModelGateway | None) -> int:
    cases_dir = Path(__file__).parent / "cases"

    suite_files = {
        "intent": cases_dir / "test-agent-001-intent.jsonl",
        "knowledge": cases_dir / "test-agent-002-knowledge.jsonl",
    }

    if args.suite == "all":
        all_metrics = EvalMetrics()
        suite_failures: dict[str, list[str]] = {}
        for name, path in suite_files.items():
            cases = load_cases(path)
            print(f"\n加载 {name}: {len(cases)} 例")
            metrics = await run_suite(
                cases,
                gateway_mode=args.gateway,
                live_gateway=live_gw,
            )
            print_report(metrics, f"TEST-AGENT-{'001' if name == 'intent' else '002'}")
            suite_passed, failures = check_thresholds(metrics)
            if not suite_passed:
                suite_failures[name] = failures
            # 合并指标
            all_metrics.total_cases += metrics.total_cases
            all_metrics.passed_cases += metrics.passed_cases
            all_metrics.failed_cases += metrics.failed_cases
            all_metrics.intent_precision_sum += metrics.intent_precision_sum
            all_metrics.intent_recall_sum += metrics.intent_recall_sum
            all_metrics.intent_case_count += metrics.intent_case_count
            all_metrics.unfounded_cases += metrics.unfounded_cases
            all_metrics.fabricated_cases += metrics.fabricated_cases
            all_metrics.case_results.extend(metrics.case_results)

        print(f"\n{'='*60}")
        print("合并指标:")
        print(f"{'='*60}")
        passed, failures = check_thresholds(all_metrics)
        failures.extend(
            f"{name}: {failure}"
            for name, child_failures in suite_failures.items()
            for failure in child_failures
        )
        passed = passed and not suite_failures
        print(
            f"总用例: {all_metrics.total_cases}, "
            f"通过: {all_metrics.passed_cases}, "
            f"失败: {all_metrics.failed_cases}"
        )
        print(
            f"精确率: {all_metrics.avg_precision:.3f}, "
            f"召回率: {all_metrics.avg_recall:.3f}, "
            f"编造率: {all_metrics.fabrication_rate:.3f}"
        )

        if args.json_report:
            report = {
                "suite": "all",
                "gateway": args.gateway,
                "total_cases": all_metrics.total_cases,
                "passed_cases": all_metrics.passed_cases,
                "failed_cases": all_metrics.failed_cases,
                "precision": round(all_metrics.avg_precision, 4),
                "recall": round(all_metrics.avg_recall, 4),
                "fabrication_rate": round(all_metrics.fabrication_rate, 4),
                "threshold_met": passed,
                "failures": failures,
                "suite_failures": suite_failures,
                "case_results": all_metrics.case_results,
            }
            report_path = Path(args.json_report)
            report_path.parent.mkdir(parents=True, exist_ok=True)
            with open(report_path, "w", encoding="utf-8") as f:
                json.dump(report, f, ensure_ascii=False, indent=2)
            print(f"\nJSON 报告已写入: {report_path}")

        return 0 if passed else 1

    else:
        path = suite_files[args.suite]
        cases = load_cases(path)
        print(f"加载 {args.suite}: {len(cases)} 例")
        metrics = await run_suite(
            cases,
            gateway_mode=args.gateway,
            live_gateway=live_gw,
        )
        suite_label = f"TEST-AGENT-{'001' if args.suite == 'intent' else '002'}"
        print_report(metrics, suite_label)

        if args.json_report:
            passed, failures = check_thresholds(metrics)
            report = {
                "suite": args.suite,
                "gateway": args.gateway,
                "total_cases": metrics.total_cases,
                "passed_cases": metrics.passed_cases,
                "failed_cases": metrics.failed_cases,
                "precision": round(metrics.avg_precision, 4),
                "recall": round(metrics.avg_recall, 4),
                "fabrication_rate": round(metrics.fabrication_rate, 4),
                "threshold_met": passed,
                "failures": failures,
                "case_results": metrics.case_results,
            }
            report_path = Path(args.json_report)
            report_path.parent.mkdir(parents=True, exist_ok=True)
            with open(report_path, "w", encoding="utf-8") as f:
                json.dump(report, f, ensure_ascii=False, indent=2)
            print(f"\nJSON 报告已写入: {report_path}")

        passed, _ = check_thresholds(metrics)
        return 0 if passed else 1


if __name__ == "__main__":
    main()
