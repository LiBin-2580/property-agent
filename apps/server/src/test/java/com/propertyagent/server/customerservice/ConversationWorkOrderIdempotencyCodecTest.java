package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.application.ConversationWorkOrderIdempotencyCodec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationWorkOrderIdempotencyCodecTest {

    private final ConversationWorkOrderIdempotencyCodec codec =
            new ConversationWorkOrderIdempotencyCodec(new ObjectMapper());

    @Test
    void physicalKeyMapsTrustedScopeToNinetyNineCharacterNamespace() {
        UUID tenant = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID community = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID actor = UUID.fromString("33333333-3333-3333-3333-333333333333");
        String key = codec.physicalKey(tenant, community, actor, "same-client-key");

        assertEquals(35, ConversationWorkOrderIdempotencyCodec.KEY_PREFIX.length());
        assertEquals(99, key.length());
        assertTrue(key.matches("createWorkOrderFromConversation:v1:[0-9a-f]{64}"));
        assertNotEquals(key, codec.physicalKey(tenant, community, UUID.randomUUID(), "same-client-key"));
        assertNotEquals(key, codec.physicalKey(tenant, community, actor, "different-client-key"));
        assertNotEquals(key, codec.physicalKey(UUID.randomUUID(), community, actor, "same-client-key"));
        assertNotEquals(key, codec.physicalKey(tenant, UUID.randomUUID(), actor, "same-client-key"));
    }

    @Test
    void sourceAndFullRequestHashesUseFixedJsonArraysAndExactValidatedText() {
        UUID unit = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID conversation = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        UUID message = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        String source = codec.sourceFingerprint(unit, null, "  leak repair  ", "13912345678");

        assertTrue(source.matches("[0-9a-f]{64}"));
        assertEquals(source, codec.sourceFingerprint(unit, null, "  leak repair  ", "13912345678"));
        assertNotEquals(source, codec.sourceFingerprint(unit, "", "  leak repair  ", "13912345678"));
        assertNotEquals(source, codec.sourceFingerprint(unit, null, "leak repair", "13912345678"));
        assertNotEquals(source, codec.sourceFingerprint(unit, null, "  leak repair  ", "13912345679"));
        assertNotEquals(codec.requestHash(conversation, message, unit, null, "x", "13912345678"),
                codec.requestHash(UUID.randomUUID(), message, unit, null, "x", "13912345678"));
    }
}
