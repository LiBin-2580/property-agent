"""Retired T03 rule baseline. Its historical tests remain; T04 work chat uses the query loop."""

import re
import unicodedata
from typing import Literal

from pydantic import BaseModel, ConfigDict


class FinanceIntent(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")
    kind: Literal["UNPAID", "OVERDUE", "CLARIFY"]
    year: int | None = None
    month: int | None = None
    days: int | None = None


_MONTHS = {
    name: i
    for i, name in enumerate(
        ("一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二"), 1
    )
}
_DIGITS = {c: i for i, c in enumerate("零一二三四五六七八九")}
_PREFIX = r"(?:请)?(?:帮我|给我|我想)?(?:(?:查询|查一下|查一查|查查|查下|查|看看|看一下|看下),?)?"
_UNPAID = r"(?:未缴(?:清|纳)?|未交(?:清)?|未付(?:清)?|没(?:有)?[交缴](?:清)?|还没[交缴])"
_FEE = r"(?:物业费|物业费用)"
_PEOPLE = r"(?:几(?:个|位)?人|几位|多少(?:个|位)?人|多少位)"
_MONTH_QUERY = re.compile(
    _PREFIX
    + r"(?:(?P<year>[1-9][0-9]{3})年)?"
    + r"(?P<month>[0-9]{1,2}|[一二三四五六七八九十]{1,2})月份?(?:账期)?(?:的)?"
    + rf"(?:{_FEE})?(?:(?:到现在|截至今天|目前|现在))?"
    + rf"(?:(?:还)?(?:有)?{_PEOPLE}(?:还)?{_UNPAID}(?:{_FEE})?|"
    + rf"{_UNPAID}(?:{_FEE})?(?:的)?(?:人数|人员数|(?:还)?有{_PEOPLE})?)"
    + r"(?:了|呢|吗)?"
)
_OVERDUE = re.compile(
    r"(?:请)?(?:那就|那|再)?(?:只(?:看|查|要|统计)|筛选|仅看|只筛|只保留)?"
    r"(?:已(?:经)?)?(?P<subject>逾期|拖了)?(?P<comparison>满|至少|不少于|超过|多于|大于)?"
    r"(?P<days>[0-9]{1,4}|[零一二三四五六七八九十]{1,3})天(?P<inclusive_suffix>及?以上)?(?:的)?(?:呢|吧)?"
)


def _days(text: str) -> int | None:
    if text.isascii():
        return int(text)
    if text in _DIGITS:
        return _DIGITS[text]
    if re.fullmatch(r"[一二三四五六七八九]?十[一二三四五六七八九]?", text):
        tens, ones = text.split("十")
        return 10 * _DIGITS.get(tens, 1) + _DIGITS.get(ones, 0)
    return None


def _minimum_days(match: re.Match[str]) -> int | None:
    value = _days(match["days"])
    if value is None:
        return None
    if match["comparison"] in {"超过", "多于", "大于"}:
        if match["inclusive_suffix"]:
            return None
        # The billing tool filters whole calendar days by an inclusive lower bound.
        value += 1
    elif not (match["comparison"] or match["inclusive_suffix"] or match["subject"] == "逾期"):
        return None
    return value if 1 <= value <= 3650 else None


def interpret(question: str) -> FinanceIntent:
    normalized = "".join(unicodedata.normalize("NFKC", question).split()).strip("。.!！?？")
    match = _MONTH_QUERY.fullmatch(normalized)
    if match:
        value = match["month"]
        month = int(value) if value.isascii() else _MONTHS.get(value, 0)
        if 1 <= month <= 12:
            return FinanceIntent(
                kind="UNPAID", year=int(match["year"]) if match["year"] else None, month=month
            )
    match = _OVERDUE.fullmatch(normalized)
    if match and (days := _minimum_days(match)) is not None:
        return FinanceIntent(kind="OVERDUE", days=days)
    return FinanceIntent(kind="CLARIFY")
