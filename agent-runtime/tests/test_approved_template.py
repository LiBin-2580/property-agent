import json

import pytest

from model_gateway.adapter import OpenAICompatibleAdapter, verify_approved_wire
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import (
    ModelBinding,
)
from model_gateway.staff_templates import ApprovedCompletion


def template() -> ApprovedCompletion:
    return ApprovedCompletion(
        ModelBinding(model_id="deepseek-flash", config_revision=4), "CANDIDATE_CHECK"
    )


def test_permission_is_a_detached_semantic_snapshot():
    approved = template()
    req = approved.request()
    req.tools[0].parameters["private"] = "new unapproved field"
    restored = approved.request()
    assert "private" not in restored.tools[0].parameters
    raw = json.dumps(
        OpenAICompatibleAdapter._payload(restored, restored.binding.model_id),
        sort_keys=True,
        separators=(",", ":"),
    ).encode()
    verify_approved_wire(raw, approved)


@pytest.mark.parametrize("mutation", ["extra", "tool", "message", "model", "control"])
def test_semantically_different_final_wire_is_rejected(mutation):
    approved = template()
    req = approved.request()
    wire = OpenAICompatibleAdapter._payload(req, req.binding.model_id)
    if mutation == "extra":
        wire["tenant"] = "outside permission"
    elif mutation == "tool":
        wire["tools"][0]["function"]["parameters"]["arbitrary"] = True
    elif mutation == "message":
        wire["messages"][0]["content"] = "outside permission"
    elif mutation == "model":
        wire["model"] = "deepseek-v4-pro"
    else:
        wire["thinking"] = {"type": "enabled"}
    with pytest.raises(ModelGatewayError):
        verify_approved_wire(
            json.dumps(wire, sort_keys=True, separators=(",", ":")).encode(), approved
        )
