package com.propertyagent.server.agentbridge.application;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class RuntimeClientTest {

    @Test
    void payloadObjectDecodesJsonObjectInsteadOfDoubleEncodingIt() {
        Object payload = RuntimeClient.payloadObject("{\"conversationId\":\"abc\",\"attempt\":1}");

        Map<?, ?> decoded = assertInstanceOf(Map.class, payload);
        assertEquals("abc", decoded.get("conversationId"));
        assertEquals(1, decoded.get("attempt"));
    }
}
