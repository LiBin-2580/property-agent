"""Build complete employee-facing claims from Java's typed read results."""

from collections.abc import Iterable
from dataclasses import dataclass

from agents.staffassistant.queryloop.contracts import Observation, strict_load

NAMES = {
    "fin.bills.unpaid_query": "未缴物业费",
    "fin.bills.collection_summary": "收款汇总",
    "fin.bills.query": "账单明细",
    "fin.arrears.query": "欠费概况",
    "fin.charge_standard.query": "收费标准",
    "fin.collection.tasks": "催缴任务",
    "ops.audit.query": "审计概况",
    "ops.approval.query": "审批概况",
    "ops.audit_exception.query": "审计异常处置",
    "ops.dashboard.overview": "运营看板",
    "kb.article.search": "制度检索",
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


def _long_field(row: dict[str, object], key: str, limit: int) -> str | None:
    """Published knowledge titles/snippets may exceed the generic label limit."""
    value = row.get(key)
    if not isinstance(value, str):
        return None
    text = " ".join(value.split())
    return text if text and len(text) <= limit else None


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
        elif key == "fin.bills.query":
            totals = _fields(data, (("total", "账单 ", " 张"),))
            headers.append(
                f"第{o.step.stepNo}步 · 账单明细：{totals or '没有可核对的汇总字段'}。"
            )
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("billNo", "账单 ", ""),
                            ("feeType", "费种 ", ""),
                            ("periodStart", "账期起 ", ""),
                            ("periodEnd", "至 ", ""),
                            ("amount", "应收 ", " 元"),
                            ("paidAmount", "已收 ", " 元"),
                            ("unpaidAmount", "未收 ", " 元"),
                            ("dueDate", "到期 ", ""),
                            ("status", "状态 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "fin.arrears.query":
            totals = _fields(data, (("asOfDate", "统计日 ", ""), ("total", "欠费 ", " 张")))
            stages = data.get("stageCounts")
            stage_text = ""
            if isinstance(stages, dict):
                stage_parts = []
                for stage_key, label in (
                    ("days1To6", "1–6 天 "),
                    ("days7To14", "7–14 天 "),
                    ("days15To29", "15–29 天 "),
                    ("days30Plus", "30 天以上 "),
                ):
                    stage_value = stages.get(stage_key)
                    if type(stage_value) is int and stage_value >= 0:
                        stage_parts.append(f"{label}{stage_value} 张")
                stage_text = "，".join(stage_parts)
            header = f"第{o.step.stepNo}步 · 欠费概况：{totals or '没有可核对的汇总字段'}。"
            if stage_text:
                header += f"阶段分布：{stage_text}。"
            headers.append(header)
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("billNo", "账单 ", ""),
                            ("feeType", "费种 ", ""),
                            ("dueDate", "到期 ", ""),
                            ("unpaidAmount", "未收 ", " 元"),
                            ("arrearsDays", "逾期 ", " 天"),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
        elif key == "fin.charge_standard.query":
            totals = _fields(data, (("total", "标准 ", " 条"),))
            headers.append(
                f"第{o.step.stepNo}步 · 收费标准：{totals or '没有可核对的汇总字段'}。"
            )
            for row in rows:
                if isinstance(row, dict):
                    value = _fields(
                        row,
                        (
                            ("standardName", "标准 ", ""),
                            ("feeType", "费种 ", ""),
                            ("unitPrice", "单价 ", " 元"),
                            ("billingPeriod", "周期 ", ""),
                            ("status", "状态 ", ""),
                            ("effectiveFrom", "生效 ", ""),
                            ("effectiveTo", "截止 ", ""),
                        ),
                    )
                    if value:
                        details.append(f"第{o.step.stepNo}步明细：{value}。")
            history = data.get("history")
            if isinstance(history, list):
                for row in history:
                    if isinstance(row, dict):
                        value = _fields(
                            row,
                            (
                                ("standardName", "标准 ", ""),
                                ("oldUnitPrice", "原价 ", " 元"),
                                ("newUnitPrice", "新价 ", " 元"),
                                ("effectiveFrom", "生效 ", ""),
                                ("createdAt", "创建 ", ""),
                            ),
                        )
                        if value:
                            details.append(f"第{o.step.stepNo}步调价历史：{value}。")
            if data.get("historyTruncated") is True:
                details.append(f"第{o.step.stepNo}步调价历史：仅展示前 10 个标准。")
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
        elif key == "ops.dashboard.overview":
            metrics = data.get("metrics")
            parts = []
            if isinstance(metrics, dict):
                for field, label in (
                    ("pendingWorkItems", "待办 "),
                    ("overdueWorkOrders", "逾期工单 "),
                    ("pendingApprovals", "待审批 "),
                    ("activeDisputes", "活跃争议 "),
                    ("arrearsBillCount", "欠费账单 "),
                ):
                    metric_value = _field(metrics, field)
                    parts.append(
                        f"{label}{metric_value} 条"
                        if metric_value is not None
                        else f"{label}暂不可用"
                    )
                amount = _field(metrics, "arrearsAmount")
                parts.append(
                    f"欠费金额 {amount} 元" if amount is not None else "欠费金额暂不可用"
                )
            as_of = _field(data, "asOf")
            health = _field(data, "health")
            health_label = {
                "ATTENTION": "需关注",
                "NO_ALERT": "无告警",
                "UNAVAILABLE": "暂不可用",
            }.get(health or "", health or "未知")
            headers.append(
                f"第{o.step.stepNo}步 · 运营看板"
                + (f"（{as_of}）" if as_of else "")
                + f"：健康度 {health_label}；"
                + ("，".join(parts) if parts else "没有可核对的指标字段")
                + "。"
            )
            if "activityAvailable" in data:
                if data.get("activityAvailable") is False:
                    details.append(f"第{o.step.stepNo}步动态：当前暂不可用。")
                else:
                    activity = data.get("activity")
                    for row in activity if isinstance(activity, list) else []:
                        if isinstance(row, dict):
                            value = _fields(
                                row, (("type", "类型 ", ""), ("occurredAt", "时间 ", ""))
                            )
                            if value:
                                details.append(f"第{o.step.stepNo}步动态：{value}。")
        elif key == "kb.article.search":
            headers.append(
                f"第{o.step.stepNo}步 · 制度检索：本次返回 {o.rows} 条"
                "（基于已发布知识修订版，非实时业务数据）。"
            )
            if data.get("internalWikiExcluded") is True:
                headers.append("当前小区未开启内部知识外发，本次仅检索对外公开知识。")
            for row in rows:
                if isinstance(row, dict):
                    parts = []
                    title = _long_field(row, "title", 200)
                    category = _field(row, "category")
                    revision_no = row.get("revisionNo")
                    section_heading = _long_field(row, "sectionHeading", 300)
                    snippet = _long_field(row, "snippet", 210)
                    if title:
                        parts.append(f"标题 {title}")
                    if category:
                        parts.append(f"分类 {category}")
                    if type(revision_no) is int and revision_no > 0:
                        parts.append(f"修订版 v{revision_no}")
                    if section_heading:
                        parts.append(f"章节 {section_heading}")
                    if snippet:
                        parts.append(f"摘要 {snippet}")
                    if parts:
                        details.append(f"第{o.step.stepNo}步明细：{'，'.join(parts)}。")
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
