"""Per-turn staff assistant entry point. The caller supplies the admitted binding."""

from model_gateway.adapter import OpenAICompatibleAdapter
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import Completion
from model_gateway.schemas import ChatCompletionResponse, ErrorCategory, StructuredRequest
from model_gateway.staff_templates import ApprovedCompletion


class ModelGateway:
    def __init__(self, client: ModelGatewayClient, catalog: ModelCatalog) -> None:
        self._client = client
        self._adapter = OpenAICompatibleAdapter(client, catalog)
        self._catalog = catalog

    @property
    def repair_vision_enabled(self) -> bool:
        entry = self._catalog.find(self._client.deployed_model)
        return self._client.repair_vision_enabled and entry is not None and entry.state == "ACTIVE"

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        """Existing three business graphs keep the deployment's immutable default binding."""
        if request.images and not self.repair_vision_enabled:
            raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Repair vision is not available")
        return await self._adapter.complete_structured(
            request, agent_run_id=agent_run_id, max_retries=max_retries,
            attempt_timeout=attempt_timeout,
        )

    async def complete(
        self,
        permission: ApprovedCompletion,
        *,
        agent_run_id: str,
    ) -> Completion:
        if type(permission) is not ApprovedCompletion:
            raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Missing outbound permission")
        request = permission.request()
        self.check_capabilities(
            request.binding.model_id,
            tools=bool(request.tools),
            output_tokens=request.max_output_tokens,
            require_active=permission.template == "QUERY_LOOP_SUMMARY",
        )
        return await self._adapter.complete(
            request, agent_run_id=agent_run_id, permission=permission
        )

    def check_capabilities(
        self, model_id: str, *, tools: bool, output_tokens: int, require_active: bool = False,
    ) -> None:
        entry = self._catalog.find(model_id)
        if entry is None:
            raise ModelGatewayError(ErrorCategory.MODEL_NOT_FOUND, "Unknown model")
        if entry.state == "REVOKED" or (require_active and entry.state != "ACTIVE"):
            raise ModelGatewayError(ErrorCategory.MODEL_DISABLED, "Model use revoked")
        if (tools and not entry.supportsTools) or output_tokens > entry.maxOutputTokens:
            raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Unsupported model capability")
