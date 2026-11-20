"""An unregistered semantic snapshot cannot acquire a network send permission."""

import pytest

from model_gateway.client import ModelGatewayError
from model_gateway.contracts import CompletionRequest, Message, ModelBinding
from model_gateway.staff_templates import ApprovedCompletion


def test_arbitrary_snapshot_cannot_acquire_approval():
    request = CompletionRequest(
        binding=ModelBinding(model_id="deepseek-flash", config_revision=1),
        messages=(Message(role="user", content="unregistered fixture"),),
    )
    with pytest.raises((TypeError, ModelGatewayError)):
        ApprovedCompletion(request.model_dump_json()).request()


@pytest.mark.parametrize(
    "template, argument",
    [
        ("unregistered-example", None),
        ("MODEL_CHECK", "arbitrary text"),
        ("DISPATCH_NEXT", "true"),
        ("DISPATCH_QUERY", True),
    ],
)
def test_unknown_template_or_wrong_argument_never_opens_a_send(template, argument):
    binding = ModelBinding(model_id="deepseek-flash", config_revision=1)
    with pytest.raises(ModelGatewayError):
        ApprovedCompletion(binding, template, argument).request()
