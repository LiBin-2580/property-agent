import pytest

from agents.staffassistant.finance_intent import interpret


@pytest.mark.parametrize(
    "question,year",
    [
        ("3 月未缴", None),
        ("三月还有几个人没交物业费？", None),
        ("查一下2026年3月份有多少人没缴物业费", 2026),
        ("帮我查３月物业费未缴人数", None),
        ("帮我看下三月份还有多少人没交物业费", None),
        ("帮我看下，2026年三月份还有多少人没交物业费？", 2026),
    ],
)
def test_month_query(question, year):
    assert interpret(question).model_dump(exclude_none=True) == (
        {"kind": "UNPAID", "month": 3} | ({"year": year} if year else {})
    )


@pytest.mark.parametrize(
    "question", ["只看逾期满 15 天", "只要逾期十五天以上的", "再只看逾期15天及以上"]
)
def test_inclusive_filter(question):
    assert interpret(question).model_dump(exclude_none=True) == {"kind": "OVERDUE", "days": 15}


@pytest.mark.parametrize(
    "question,minimum",
    [
        ("那只看拖了至少15天的", 15),
        ("那只看拖了十五天以上的", 15),
        ("至少 15 天", 15),
        ("只看逾期超过15天的", 16),
        ("那只看拖了超过十五天的", 16),
        ("超过 15 天", 16),
        ("超过0天的", 1),
        ("拖了至少3650天", 3650),
        ("只看逾期超过3649天的", 3650),
    ],
)
def test_spoken_followup_returns_an_inclusive_calendar_day_minimum(question, minimum):
    assert interpret(question).model_dump(exclude_none=True) == {"kind": "OVERDUE", "days": minimum}


@pytest.mark.parametrize(
    "question",
    [
        "3月和4月未缴人数",
        "只看逾期不超过15天",
        "那只看拖了超过15天以上的",
        "那只看拖了至少15天但不到30天的",
        "只看超过3650天的",
        "至少3651天",
        "超过十十天",
        "只看拖了15天的",
        "请发催缴",
        "3月停车费未缴",
        "3月未缴金额",
        "3月欠费人数",
        "3月欠缴人数",
        "查13月未缴人数",
        "只看逾期0天",
        "3月未缴，把明细发出去",
        "逾期十十天",
        "12月未缴人数和金额",
    ],
)
def test_ambiguous_or_different_request_requires_clarification(question):
    assert interpret(question).kind == "CLARIFY"
