package com.propertyagent.server.agentbridge.modelsetting;

/** Safe outcomes shared by diagnostics and the read-only employee task. */
public enum AssistantFailure {
    MODEL_UNAVAILABLE,
    ACCESS_CHANGED,
    PROVIDER_AUTH,
    RATE_LIMITED,
    INVALID_MODEL_OUTPUT,
    RESULT_UNKNOWN,
    EXPIRED,
    SERVICE_UNAVAILABLE,
    POLICY_DENIED,
    DEPLOYMENT_CHANGED;

    static AssistantFailure runtimeCode(String code) {
        return switch (code) {
            case "MODEL_UNAVAILABLE", "MODEL_NOT_FOUND", "MODEL_DISABLED", "CIRCUIT_OPEN" ->
                    MODEL_UNAVAILABLE;
            case "AUTHENTICATION", "PROVIDER_AUTH" -> PROVIDER_AUTH;
            case "RATE_LIMITED", "QUOTA_EXCEEDED" -> RATE_LIMITED;
            case "INVALID_MODEL_OUTPUT", "INVALID_REQUEST" -> INVALID_MODEL_OUTPUT;
            case "POLICY_DENIED", "FORBIDDEN" -> POLICY_DENIED;
            case "DEPLOYMENT_CHANGED" -> DEPLOYMENT_CHANGED;
            case "TIMEOUT", "RESULT_UNKNOWN" -> RESULT_UNKNOWN;
            case "PROVIDER_ERROR", "SERVICE_UNAVAILABLE" -> SERVICE_UNAVAILABLE;
            default -> RESULT_UNKNOWN;
        };
    }
}
