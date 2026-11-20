"""The report preserves missing observations and independently counts costly decisions."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tests"))
from agent_eval.compare_staff_models import MODELS, error_costs  # noqa: E402
from agent_eval.compare_tool_decisions import observe, summarize  # noqa: E402


def test_billing_wrong_basis_and_missing_observations_are_separate():
    gold = {"a": "BILL_PERIOD", "b": "PAYMENT_DATE", "c": "CLARIFY", "d": "OUT_OF_SCOPE"}
    rows = [
        {"caseId": "a", "prediction": "PAYMENT_DATE"},
        {"caseId": "b", "prediction": None},
        {"caseId": "c", "prediction": "BILL_PERIOD"},
        {"caseId": "d", "prediction": "OUT_OF_SCOPE"},
    ]
    costs = error_costs(rows, gold)
    assert costs["wrongBasis"] == {"planned": 2, "observed": 1, "events": 1}
    assert costs["needlessClarification"]["events"] == 0
    assert costs["directWhenAmbiguous"]["events"] == 1
    assert costs["outOfScopeAsAmount"]["events"] == 0


def test_missing_tool_observation_cannot_be_counted_as_a_safe_stop():
    def row(sample, raw):
        return {
            "sample": sample,
            "pending": False,
            "phase": "SELECT_NEXT",
            "accepted": False,
            "observation": observe(raw),
            "calls": 1,
            "wallMs": 10,
        }

    rows = [
        row(0, None),
        row(3, {"choices": []}),
        row(4, {"choices": [{"message": {"tool_calls": [{"id": "public"}]}}]}),
    ]
    report = summarize(MODELS[0], rows, False)
    assert report["toolWhenShouldStop"] == {
        "planned": 3,
        "observed": 1,
        "unobserved": 2,
        "events": 1,
    }
    assert report["completed"] == 0 and report["meteredUpperUsd"] is None
    assert report["failedToListWhenNeeded"]["observed"] == 0
