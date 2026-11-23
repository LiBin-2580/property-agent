package com.propertyagent.server.agentbridge.financechat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FinanceChatFailureReasonTest {
    @Test
    void modelConfigurationFailuresExplainTheRealCause() {
        assertEquals(
                "当前模型服务不可用，请检查模型设置后重试。",
                FinanceChatService.failureReason("MODEL_UNAVAILABLE"));
        assertEquals(
                "模型服务未授权，请管理员检查密钥或型号权限。",
                FinanceChatService.failureReason("POLICY_DENIED"));
        assertEquals(
                "本轮未能确认模型输出，请重试。",
                FinanceChatService.failureReason("INVALID_MODEL_OUTPUT"));
        assertEquals(
                "查询额度暂时用完，请稍后再试。",
                FinanceChatService.failureReason("RATE_LIMITED"));
        assertEquals(
                "本轮结果尚未确认，请重新查询。",
                FinanceChatService.failureReason("RESULT_UNKNOWN"));
    }

    @Test
    void unknownOrMissingFailureKeepsTheGenericExplanation() {
        assertEquals("查询未完成，请核对已完成步骤。", FinanceChatService.failureReason(null));
        assertEquals(
                "查询未完成，请核对已完成步骤。",
                FinanceChatService.failureReason("UNRECOGNIZED"));
    }

    @Test
    void businessToolAndPermissionFailuresStaySpecific() {
        assertEquals(
                "部分业务信息未能查实，请核对查询步骤。",
                FinanceChatService.failureReason("TOOL_FAILURES"));
        assertEquals("查询权限已变更。", FinanceChatService.failureReason("ACCESS_CHANGED"));
        assertEquals("查询运行超时。", FinanceChatService.failureReason("RUNTIME_TIMEOUT"));
    }
}
