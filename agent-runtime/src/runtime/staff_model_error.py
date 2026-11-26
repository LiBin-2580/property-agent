"""Safe model failure contract shared by signed staff workflows."""

from fastapi.responses import JSONResponse

from model_gateway.client import ModelGatewayError
from model_gateway.schemas import ErrorCategory


def model_failure_response(error: ModelGatewayError) -> JSONResponse:
    code = error.category.value
    if error.category == ErrorCategory.TIMEOUT:
        code = "RESULT_UNKNOWN"
    elif error.category == ErrorCategory.PROVIDER_ERROR:
        if error.status_code in {401, 403}:
            code = "PROVIDER_AUTH"
        elif error.status_code is None:
            # Losing the HTTP reply does not establish whether the supplier ran the request.
            code = "RESULT_UNKNOWN"
    status = 502 if error.category == ErrorCategory.INVALID_MODEL_OUTPUT else 503
    return JSONResponse({"code": code}, status_code=status)
