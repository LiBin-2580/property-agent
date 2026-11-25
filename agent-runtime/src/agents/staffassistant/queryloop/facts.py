"""Build complete employee-facing claims from Java's typed read results."""

from collections.abc import Iterable
from dataclasses import dataclass

from agents.staffassistant.queryloop.contracts import Observation, strict_load

NAMES = {
    "fin.bills.unpaid_query": "未缴物业费",
    "fin.bills.collection_summary": "收款汇总",
    "fin.collection.tasks": "催缴任务",
    "ops.audit.query": "审计概况",
    "ops.approval.query": "审批概况",
    "ops.audit_exception.query": "审计异常处置",
    "wo.work_order.overview": "工单概况",
    "cs.conversation.overview": "会话统计",
}
_STATUSES = {"ACTIVE": "进行中", "PAUSED": "已暂停", "COMPLETED": "已完成", "CANCELLED": "已取消"}
_LIMIT = 2000


def _field(row: dict[str, object], key: str) -> str | None:
    value = row.get(key)
    if type(value) is int and value >= 0:
        return str(value)
    if not isinstance(value, str) or not value.strip() or len(value) > 160:
        return None
    # A database label is one field, not an opportunity to inject additional fact lines.
    return " ".join(value.split())


def _fields(data: dict[str, object], fields: tuple[tuple[str, str, str], ...]) -> str:
    details = []
    for key, label, unit in fields:
        value = _field(data, key)
        if value is not None:
            details.append(f"{label}{value}{unit}")
    return "，".join(details)


@dataclass(frozen=True)
class Facts:
    headers: tuple[str, ...]
    details: tuple[str, ...]
    unqueried: tuple[str, ...]

    def summarize(self, limit: int = _LIMIT) -> str:
        footer = "本轮未查询：" + "、".join(self.unqueried) + "。" if self.unqueried else ""
        lines: list[str] = []
        used = len(footer) + 1
        for detail in (*self.headers, *self.details):
            if used + len(detail) + 1 > limit - 30:
                lines.append("其余明细已省略，请核对授权页面。")
                break
            lines.append(detail)
            used += len(detail) + 1
        if footer:
            lines.append(footer)
        return "\n".join(lines)


def observed_facts(observations: Iterable[Observation], available: Iterable[str]) -> Facts:
    headers: list[str] = []
    details: list[str] = []
    seen: set[str] = set()
    for o in observations:
        key = o.step.toolId
        name = NAMES.get(key, "未登记工具")
        seen.add(key)
        if o.step.status != "OK":
            headers.append(f"第{o.step.stepNo}步 · {name}未取得有效结果。")
            continue
        projection = strict_load(o.payload)
        data = projection.get("data") or {}
        rows = data.get("items", [])
        if not isinstance(rows, list):
            rows = []
        if key == "fin.bills.unpaid_query":
            filters = data.get("filters") or {}
            context = _fields(
                filters,
                (
                    ("period", "账期 ", ""),
                    ("asOfDate", "统计日 ", ""),
                    ("minArrearsDays", "逾期至少 ", " 天"),
                ),
            )
            totals = _fields(
                data,
                (
                    ("people", "已识别责任人 ", " 人"),
                    ("bills", "账单 ", " 张"),
                    ("amount", "未收 ", " 元"),
                    ("unassignedBills", "待分配 ", " 张"),
                    ("unassignedAmount", "待分配金额 ", " 元"),
                ),
            )
            if not totals:
                totals = f"查询返回 {o.rows} 条"
            headers.append(
                f"第{o.step.stepNo}步 · 未缴物业费（{context}）：{totals}。"
                if context
                else f"第{o.step.stepNo}步 · 未缴物业费：{totals}。"
            )
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("billNo", "账单 ", ""),
                            ("payerName", "责任人 ", ""),
                            ("unitName", "房屋 ", ""),
                            ("dueDate", "到期日 ", ""),
                            ("unpaidAmount", "未收 ", " 元"),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "fin.bills.collection_summary":
            totals = _fields(
                data,
                (
                    ("period", "收款登记月 ", ""),
                    ("registeredAmount", "登记 ", " 元"),
                    ("adjustedAmount", "冲减 ", " 元"),
                    ("netAmount", "净收 ", " 元"),
                ),
            )
            headers.append(f"第{o.step.stepNo}步 · 收款汇总：{totals or '没有可核对的金额字段'}。")
        elif key == "fin.collection.tasks":
            headers.append(f"第{o.step.stepNo}步 · 催缴任务：本次筛选共 {o.rows} 条。")
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(row, (("billNo", "账单 ", ""),))
                    status = _field(row, "status")
                    if status in _STATUSES:
                        value += ("，" if value else "") + "状态 " + _STATUSES[status]
                    timing = _fields(
                        row, (("stage", "阶段 ", ""), ("nextActionAt", "下次处理时间 ", ""))
                    )
                    if timing:
                        value += ("，" if value else "") + timing
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "ops.audit.query":
            headers.append(f"第{o.step.stepNo}步 · 审计概况：本次筛选共 {o.rows} 条。")
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("occurredAt", "时间 ", ""),
                            ("businessDomain", "业务域 ", ""),
                            ("action", "动作 ", ""),
                            ("result", "结果 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "ops.approval.query":
            headers.append(f"第{o.step.stepNo}步 · 审批概况：本次筛选共 {o.rows} 条。")
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("approvalRequestId", "审批编号 ", ""),
                            ("actionType", "类型 ", ""),
                            ("status", "状态 ", ""),
                            ("riskLevel", "风险 ", ""),
                            ("createdAt", "创建时间 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "ops.audit_exception.query":
            headers.append(
                f"第{o.step.stepNo}步 · 审计异常处置：本次筛选共 {o.rows} 条（不含安全域异常件）。"
            )
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("status", "状态 ", ""),
                            ("assigneeState", "归属 ", ""),
                            ("sourceBusinessDomain", "业务域 ", ""),
                            ("sourceAction", "动作 ", ""),
                            ("sourceResult", "结果 ", ""),
                            ("resolution", "结论 ", ""),
                            ("updatedAt", "更新时间 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "wo.work_order.overview":
            totals = _fields(
                data,
                (
                    ("total", "工单 ", " 条"),
                    ("overdueCount", "逾期 ", " 条"),
                    ("incompleteTimeFactCount", "时间事实不完整 ", " 条"),
                ),
            )
            headers.append(
                f"第{o.step.stepNo}步 · 工单概况：{totals or '没有可核对的汇总字段'}。"
            )
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("workOrderNo", "工单 ", ""),
                            ("category", "分类 ", ""),
                            ("status", "状态 ", ""),
                            ("riskLevel", "风险 ", ""),
                            ("assignmentState", "派单 ", ""),
                            ("expectedCompletionAt", "预计完成 ", ""),
                            ("createdAt", "创建 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "cs.conversation.overview":
            totals = _fields(
                data,
                (
                    ("statDate", "统计日 ", ""),
                    ("totalCount", "会话 ", " 个"),
                    ("openCount", "未解决 ", " 个"),
                    ("humanTakeoverCount", "人工接管 ", " 个"),
                    ("resolvedCount", "已解决 ", " 个"),
                    ("unansweredCount", "未回复 ", " 个"),
                    ("firstResponseMedianSeconds", "首响中位数 ", " 秒"),
                    ("firstResponseSampleCount", "样本 ", " 个"),
                ),
            )
            headers.append(
                f"第{o.step.stepNo}步 · 会话统计：{totals or '没有可核对的汇总字段'}。"
            )
            sources = data.get("sourceCounts")
            if isinstance(sources, dict):
                parts = [
                    f"{name} {value}"
                    for name, value in sources.items()
                    if type(value) is int and value >= 0
                ]
                if parts:
                    details.append(f"第{o.step.stepNo}步来源：{'，'.join(parts)}。")
        if (projection.get("truncated") or data.get("truncated")) and (
            key != "fin.bills.collection_summary"
        ):
            headers.append(
                f"第{o.step.stepNo}步回传了 {len(rows)} 行明细，总数 {o.rows} 条，其余未展示。"
            )
    return Facts(
        tuple(headers),
        tuple(details),
        tuple(NAMES[k] for k in available if k in NAMES and k not in seen),
    )


def verified_answer(answer: str, observations: list[Observation], available: Iterable[str]) -> str:
    if len(observations) == 1:
        only = observations[0]
        if only.step.status == "OK" and only.step.toolId == "fin.bills.unpaid_query":
            projection = strict_load(only.payload)
            data = projection.get("data", {})
            fields = [_field(data, k) for k in ("people", "bills", "amount")]
            if all(v is not None for v in fields) and not (
                projection.get("truncated") or data.get("truncated") or data.get("unassignedBills")
            ):
                people, bills, amount = fields
                summary = f"{people} 人，{bills} 张未缴，合计 {amount} 元。"
                if answer.strip() == summary:
                    return summary
    facts = observed_facts(observations, available)
    canonical = facts.summarize()
    # Exact complete fact lines may be reordered; paraphrases, a changed subject/status or
    # joining isolated values across records cannot establish the same claim.
    proposed = answer.strip().splitlines()
    correct = canonical.splitlines()
    return answer.strip() if sorted(proposed) == sorted(correct) else canonical
