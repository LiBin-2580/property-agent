"""Scope model decisions to the current conversation question and admitted source."""

import re
from datetime import date

from agents.staffassistant.queryloop.contracts import (
    ClarificationField,
    HistoricalTurn,
    ToolDecision,
    TurnInput,
    valid_clarification_value,
)
from agents.staffassistant.queryloop.state import Run

_UNPAID = "fin.bills.unpaid_query"
_TASKS = "fin.collection.tasks"
_SPACE = r"[^\S\r\n]*"
_PERIOD = re.compile(
    r"[1-9][0-9]{3}-(?:0[1-9]|1[0-2])(?![0-9])|"
    rf"(?:[1-9][0-9]{{3}}{_SPACE}年{_SPACE})?[0-9一二三四五六七八九十]+{_SPACE}月份?|"
    rf"(?:上个?|这个?|本|当|下个?){_SPACE}月份?"
)
_UNPAID_QUERY = re.compile(r"未[缴交付]|欠[费缴]|拖欠|没[有交缴]*[交缴]|还欠")
_OTHER_FEE = re.compile(r"(?:水|电|燃气|停车|车位|维修)费")
_RECEIPT = re.compile(r"实收|净收|收款|到账|已收|收了")
_RECEIPT_FEE = re.compile(rf"物业(?:管理|服务)?费|{_OTHER_FEE.pattern}")
_FEE_CATEGORY = r"(?:费种|费用类型|收费类型)"
_ALL_FEE_TYPES = rf"(?:全部|所有|全){_FEE_CATEGORY}"
_RECEIPT_BY_FEE = re.compile(rf"(?<!不)(?:按|分){_FEE_CATEGORY}|(?:各|每)(?:种|个)?费种")
_RECEIPT_ALL_FEES = re.compile(rf"{_ALL_FEE_TYPES}|(?:不分|不限|不按){_FEE_CATEGORY}")
_RECEIPT_NOT_ALL_FEES = re.compile(
    rf"(?:排除|不是|(?:不|别)(?:要|需要|按|算|查|统计)){_ALL_FEE_TYPES}"
)
_RECEIPT_SUBSET = re.compile(
    r"(?:(?:只|仅限?)(?:查|看|统计|计算|汇总|要)?|排除|不(?:含|包含|包括|计算|计入))"
    rf"(?:{_RECEIPT_FEE.pattern})"
)
_CANCEL_QUERY = r"(?:不(?:要|用|必)?|无需|别)(?:查|看|统计|计算|汇总)"
_RECEIPT_CANCELLED = re.compile(rf"^{_CANCEL_QUERY}(?!{_ALL_FEE_TYPES})|{_CANCEL_QUERY}$")
_QUERY_TOPIC = re.compile(
    r"(?:同时|另外|以及|然后|再)(?=(?:查|看|问|统计))|"
    r"(?:同时|另外|以及|然后|再|和|与|及)"
    rf"(?=(?:(?:{_RECEIPT_FEE.pattern})的?)?(?:未缴|欠费))"
)
_QUERY_FRAGMENT = re.compile(r"[，,。；;！？?!\r\n]")
_ARREARS = re.compile(r"逾期|拖欠")
_ARREARS_OVERVIEW = re.compile(
    r"欠费(?:阶段|分布|账龄|概况|情况|总额|规模|明细)|"
    r"逾期(?:阶段|分布|账龄|概况)|"
    r"(?:欠费|逾期)[^，,。；;！？?!\r\n]{0,12}"
    r"(?:[0-9零〇一二两三四五六七八九十百千]+|[超多于大]+)\s*天以上"
)
_OTHER_READ = re.compile(rf"{_UNPAID_QUERY.pattern}|{_ARREARS.pattern}|催缴")
_DAY_COUNT = re.compile(r"([0-9]+|[零〇一二两三四五六七八九十百千万]+)\s*(?:天|日)")
_OVER_DAY_CAP = re.compile(r"(?:超过|大于|多于)\s*3650\s*(?:天|日)")
_CONFLICT = re.compile(r"还是|(?:或者|或是)|或(?!者)|二选一")
_DATED_PERIOD_CONFLICT = re.compile(
    rf"(?:{_PERIOD.pattern})\s*(?:{_CONFLICT.pattern})\s*(?:{_PERIOD.pattern})"
)
_SOURCE = re.compile(
    r"(?:这|那)(?:些|批|几|[一二两三四五六七八九十0-9]+)[张笔份个]?|刚才|上(?:次|轮)|上述"
)
_COMBINATION = re.compile(r"(?:再|然后|顺便|并|同时|以及|有的话|如有).{0,18}催缴")
_ALL_BILLS = re.compile(r"全部|所有|也包含未到期")
_MONTH_REQUEST = re.compile(
    r"(?:请问|请|麻烦|您|你|能否|是否可以|要|需要|希望|想|查询|查|提供|指定|"
    r"告诉我|选择|具体|一下|的|是|未缴物业费)*"
    r"(?:哪个月(?:份)?|哪一?个?月份?|具体月份|具体账期|哪个账期|所查月份)"
    r"(?:份|或账期|的|未缴物业费|物业费|账单|呢|吗|是多少)*[？?。]?"
)
_OPS_QUERY = (
    r"审计|审批|异常处置|异常件|未认领|已认领|操作记录|操作日志|登录失败|待审批|驳回|"
    r"退回|撤回|事件"
)
_WORK_ORDER_QUERY = re.compile(r"工单|派单|接单|维修单|报修单|报修")
_CONVERSATION_QUERY = re.compile(
    r"会话|积压|首响|首次响应|响应时长|接管|未回复|未读|客服|咨询量"
)
_SUPPORT_DOMAIN = re.compile(
    rf"{_WORK_ORDER_QUERY.pattern}|{_CONVERSATION_QUERY.pattern}"
)
_SUPPORT_TOOL_IDS = frozenset({"wo.work_order.overview", "cs.conversation.overview"})
_FINANCE_DETAIL_QUERY = re.compile(
    r"账单明细|账单情况|欠费(?:明细|阶段|分布|情况)|收费标准|收费|单价|调价|费率|计费"
)
_DASHBOARD_QUERY = re.compile(
    r"运营|看板|健康度|待办|待审批|活跃争议|逾期工单|欠费规模|业务概况"
)
_KNOWLEDGE_QUERY = re.compile(
    r"制度|规定|办法|流程|知识库|知识条目|公约|守则|押金|装修|规范|指引|手册|常见问题|条款|口径|"
    r"(?<![A-Za-z])(?:SOP|FAQ)(?![A-Za-z])",
    re.IGNORECASE,
)
_FINANCE_HINT = re.compile(
    rf"{_UNPAID_QUERY.pattern}|物业费|账单|单据|催缴|{_RECEIPT.pattern}|欠费|"
    rf"收费标准|收费|单价|调价"
)
_QUERY_TOKEN = re.compile(
    rf"{_PERIOD.pattern}|{_UNPAID_QUERY.pattern}|{_ARREARS.pattern}|{_RECEIPT.pattern}|"
    rf"催缴|物业费|账单|单据|单号|费种|费用|金额|多少钱|人数|多少人|户数|几户|几个|"
    rf"欠|到期|{_OTHER_FEE.pattern}|{_DAY_COUNT.pattern}|{_OPS_QUERY}|"
    rf"{_SUPPORT_DOMAIN.pattern}|{_FINANCE_DETAIL_QUERY.pattern}|"
    rf"{_DASHBOARD_QUERY.pattern}|{_KNOWLEDGE_QUERY.pattern}",
    re.IGNORECASE,
)
# A short reference to an already admitted turn may resolve a follow-up; never treat it as chatter.
_FOLLOW_UP = re.compile(
    r"还有|再(?:查|看|说|来|算)|继续|接着|然后|刚才|上次|上面|这些|那些|他们|她们|它|呢|那"
)
_SOCIAL_GREETING = re.compile(
    r"(?:你好|您好|hi|hello|嗨|哈喽|在吗|在么|在嘛|早安|早上好|上午好|中午好|下午好|晚上好|晚安|早)"
    r"(?:呀|啊|哦|哈|呢|啦)?",
    re.IGNORECASE,
)
_SOCIAL_THANKS = re.compile(
    r"(?:谢谢|多谢|感谢|辛苦了)(?:你|您)?(?:啦|了|哈|呀)?"
)
_SOCIAL_IDENTITY = re.compile(
    r"(?:你是谁|你叫什么|你叫啥|你是什么|你是哪位|介绍一下你|你是干什么的)"
)
_SOCIAL_FAREWELL = re.compile(r"(?:再见|拜拜|bye|回头见|下次见)", re.IGNORECASE)
_SOCIAL_ACK = re.compile(r"(?:好的|好|嗯|哦|ok|收到)", re.IGNORECASE)
_CAPABILITY = re.compile(r"(?:请问)?(?:你能查什么|能查什么|你能做什么|可以查哪些业务)")


def latest_source(request: TurnInput) -> HistoricalTurn | None:
    context = request.conversationContext
    if context is None or not context.recentTurns:
        return None
    return context.recentTurns[context.sourceIndex if context.sourceIndex is not None else -1]


def unsupported_receipt_scope(question: str) -> str | None:
    for topic in _QUERY_TOPIC.split(re.sub(r"[^\S\r\n]+", "", question)):
        # Keep adjacent qualifiers with a receipt query, without importing the fee scope
        # from a cancelled receipt or a separate unpaid or collection-task fragment.
        fragments = []
        for fragment in _QUERY_FRAGMENT.split(topic):
            if _RECEIPT.search(fragment):
                if _RECEIPT_CANCELLED.search(fragment):
                    continue
            elif _OTHER_READ.search(fragment):
                continue
            fragments.append(fragment)
        receipt = "，".join(fragments)
        if _RECEIPT.search(receipt) and (
            _RECEIPT_NOT_ALL_FEES.search(receipt)
            or _RECEIPT_BY_FEE.search(receipt)
            or _RECEIPT_SUBSET.search(receipt)
            or (_RECEIPT_FEE.search(receipt) and not _RECEIPT_ALL_FEES.search(receipt))
        ):
            return "收款汇总按实际收款登记日期统计自然月的全部费种，暂不支持按费种统计实收。"
    return None


def _support_only(request: TurnInput) -> bool:
    question = request.question
    if _SUPPORT_DOMAIN.search(question) and _FINANCE_HINT.search(question) is None:
        return True
    return (
        request.lastToolId in _SUPPORT_TOOL_IDS
        and _FINANCE_HINT.search(question) is None
        and (_ARREARS.search(question) is not None or _FOLLOW_UP.search(question) is not None)
    )


def _support_non_query_guidance(text: str) -> str | None:
    if _SUPPORT_DOMAIN.search(text) is None:
        return None
    if _SUPPORT_DOMAIN.fullmatch(text):
        return "工单、派单与会话统计是只读查询；具体办理请到对应页面由人工操作。"
    return None


_UNPAID_ROLES = frozenset({"ROLE-001", "ROLE-003"})


def _skip_unpaid_clarification(request: TurnInput) -> bool:
    """制度/SOP 检索问题，或非财务追问场景下无未缴账单权限的角色（如 ROLE-002），不拦去补录账期。"""
    if _KNOWLEDGE_QUERY.search(request.question) is not None:
        return True
    return request.lastToolId != _UNPAID and set(request.effective_roles).isdisjoint(_UNPAID_ROLES)


def missing_unpaid_period(request: TurnInput) -> bool:
    question = request.question
    if _support_only(request) or _skip_unpaid_clarification(request):
        return False
    if not (_UNPAID_QUERY.search(question) or _ARREARS.search(question)):
        return False
    if "物业费" not in question and _OTHER_FEE.search(question):
        return False
    # 欠费阶段/账龄是聚合概况，不依赖账单账期；只有明确指向账单清单时才要求账期。
    if (
        _ARREARS_OVERVIEW.search(question)
        and _PERIOD.search(question) is None
        and ("账单" not in question or "欠费账单" in question)
    ):
        return False
    if _DATED_PERIOD_CONFLICT.search(question):
        return True
    if _PERIOD.search(question) or request.sourceFilters is not None:
        return False
    source = latest_source(request)
    return not (
        source
        and (source.period or (
            source.clarificationAnswer
            and valid_clarification_value("period", source.clarificationAnswer)
        ))
        and (_SOURCE.search(question) or "现在还欠" in question)
    )


def required_clarification(request: TurnInput) -> ClarificationField | None:
    if missing_unpaid_period(request):
        return "period"
    question = request.question
    if _support_only(request) or _skip_unpaid_clarification(request):
        return None
    if not _ARREARS.search(question) or ("物业费" not in question and _OTHER_FEE.search(question)):
        return None
    source = request.sourceFilters or latest_source(request)
    thresholds = _DAY_COUNT.findall(question)
    if _CONFLICT.search(question) and (
        len(thresholds) > 1 or re.search(r"未到期|未逾期|全部", question)
    ):
        return "minArrearsDays"
    if _OVER_DAY_CAP.search(question) or any(
        t.isascii() and (len(t) > 4 or not 1 <= int(t) <= 3650) for t in thresholds
    ):
        return "minArrearsDays"
    if (
        not thresholds
        and (source is None or source.minArrearsDays is None)
        and re.search(r"较久|比较久|很久|一段时间|超过多少|至少多少|多少天以上", question)
    ):
        return "minArrearsDays"
    return None


def ambiguous_billing_reference(request: TurnInput) -> bool:
    source = latest_source(request)
    return fixed_collection_question(request) and not (source and source.billNos)


def is_month_request(answer: str) -> bool:
    return _MONTH_REQUEST.fullmatch("".join(answer.split())) is not None


def _normalized(question: str) -> str:
    return "".join(question.split()).strip("。.!！?？~～,，;；:：")


def _is_capability_question(question: str) -> bool:
    return _CAPABILITY.fullmatch(_normalized(question).removeprefix("请问")) is not None


def _capability_text(run: Run) -> str:
    labels = {
        _UNPAID: "未缴物业费",
        "fin.bills.collection_summary": "收款汇总",
        "fin.bills.query": "账单明细",
        "fin.arrears.query": "欠费概况",
        "fin.charge_standard.query": "收费标准",
        _TASKS: "催缴任务",
        "ops.audit.query": "审计概况",
        "ops.approval.query": "审批概况",
        "ops.audit_exception.query": "审计异常处置",
        "ops.dashboard.overview": "运营看板",
        "kb.article.search": "制度检索",
        "wo.work_order.overview": "工单概况",
        "cs.conversation.overview": "会话统计",
    }
    available = [
        labels[t.id]
        for t in run.catalog.for_roles(run.request.effective_roles)
        if t.id in labels
    ]
    return (
        "当前账号可查询" + "、".join(available) + "。"
        if available
        else "当前账号暂无可用查询工具。"
    )


def _guidance_text(run: Run) -> str:
    capability = _capability_text(run)
    return (
        capability
        if capability.endswith("查询工具。")
        else capability + "请告诉我需要查询的业务和时间范围。"
    )


def unsupported_guidance(run: Run) -> str:
    """确定性能力引导，供 0 工具步骤的兜底使用（不含业务事实）。"""
    return _guidance_text(run)


def support_domain_guidance(question: str) -> str | None:
    """Deterministic guidance for a support-domain FINAL that has no tool evidence."""
    if _SUPPORT_DOMAIN.search(question) is None:
        return None
    return "工单、派单与会话统计是只读查询；具体办理请到对应页面由人工操作。"


def unanswerable_follow_up(run: Run) -> bool:
    """带追问词但没有任何业务标记的问题（如“再看看天气”）。"""
    text = _normalized(run.request.question)
    return _FOLLOW_UP.search(text) is not None and _QUERY_TOKEN.search(text) is None


def is_non_query_question(question: str) -> bool:
    """True only when the text carries no query or admitted follow-up signal."""
    text = _normalized(question)
    return _QUERY_TOKEN.search(text) is None and _FOLLOW_UP.search(text) is None


def non_query_guidance(run: Run, *, include_capability: bool = True) -> str | None:
    """A deterministic, fact-free reply for chatter and unsupported topics.

    The graph handles these before calling the model; the node fallback handles inputs that
    still reach the loop. Model-generated text is never published through this path.
    """
    text = _normalized(run.request.question)
    if _is_capability_question(text):
        return _capability_text(run) if include_capability else None
    if (support := _support_non_query_guidance(text)) is not None:
        return support + _guidance_text(run)
    if _SOCIAL_GREETING.fullmatch(text):
        return "您好，我是物业工作对话助手。" + _guidance_text(run)
    if _SOCIAL_THANKS.fullmatch(text):
        return "不客气。如需继续查询，请告诉我需要查询的业务和时间范围。"
    if _SOCIAL_IDENTITY.fullmatch(text):
        return "我是物业工作对话助手。" + _capability_text(run)
    if _SOCIAL_FAREWELL.fullmatch(text):
        return "再见。需要时随时找我查询业务数据。"
    if _SOCIAL_ACK.fullmatch(text):
        return "好的。如需查询，请告诉我需要查询的业务和时间范围。"
    if not is_non_query_question(run.request.question):
        return None
    return _guidance_text(run)


def capability_answer(run: Run) -> str | None:
    return _capability_text(run) if _is_capability_question(run.request.question) else None


def recent_months(today: date) -> list[str]:
    index = today.year * 12 + today.month - 1
    options = []
    for offset in (1, 2, 3):
        year, month = divmod(index - offset, 12)
        if year >= 1000:
            options.append(f"{year:04}-{month + 1:02}")
    return options


def fixed_collection_question(request: TurnInput) -> bool:
    text = request.question
    return bool(
        "催缴" in text
        and _SOURCE.search(text)
        and not (_UNPAID_QUERY.search(text) and _COMBINATION.search(text))
        and "现在还欠" not in text
    )


def incomplete_collection_query(run: Run) -> bool:
    if "催缴" not in run.request.question or not run.unpaid or not run.unpaid.bills:
        return False
    # A refreshed unpaid query produces a new bill set; any collection check must follow it.
    for observation in reversed(run.observations):
        if observation.step.toolId == _TASKS:
            return False  # grounded_answer separately handles failed reads.
        if observation.step.toolId == _UNPAID:
            return True
    return False


def needs_narrower_bill_set(run: Run) -> bool:
    """A combined lookup can continue only with the full, bounded membership."""
    request = run.request
    result = run.unpaid
    return (
        result is not None
        and (result.bills > 20 or result.bills != len(result.billNos))
        and incomplete_collection_query(run)
        and all(o.step.status == "OK" for o in run.observations)
        and _DAY_COUNT.search(request.question) is None
        and _ALL_BILLS.search(request.question) is None
        and (request.sourceFilters is None or request.sourceFilters.minArrearsDays is None)
    )


def scoped_decision(run: Run, decision: ToolDecision) -> ToolDecision | None:
    """Return the actual read to execute, or stop when its source cannot be established."""
    request = run.request
    fixed = fixed_collection_question(request)
    if decision.tool_id == _UNPAID and "现在还欠" in request.question:
        if _PERIOD.search(request.question):
            return decision
        source = latest_source(request) or request.sourceFilters
        if not source or not source.period:
            return None
        args = decision.arguments.copy()
        # The selected turn fixes the original billing month. Java binds its as-of date.
        args["period"] = source.period
        if source.minArrearsDays is not None and "天" not in request.question:
            args["minArrearsDays"] = source.minArrearsDays
        return decision.model_copy(update={"arguments": args})
    if decision.tool_id != _TASKS:
        return decision

    # A fixed-source follow-up must not refresh its membership from today's unpaid ledger.
    # In a combined fresh query the successful unpaid result owns the selector instead.
    if fixed:
        source = latest_source(request)
        ids = source.billNos if source else None
    elif run.unpaid is not None:
        ids = run.unpaid.billNos if run.unpaid.bills == len(run.unpaid.billNos) else None
    else:
        if re.search(r"(?:整个|全|本)小区", request.question):
            return decision
        ids = tuple(
            dict.fromkeys(re.findall(r"(?<![A-Z0-9])[A-Z][0-9]{2}(?![A-Z0-9])", request.question))
        )
    if not ids or len(ids) > 20 or len(set(ids)) != len(ids):
        return None
    return decision.model_copy(update={"arguments": decision.arguments | {"billNos": list(ids)}})
