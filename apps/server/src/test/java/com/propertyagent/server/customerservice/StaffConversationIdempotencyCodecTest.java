package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.application.StaffConversationIdempotencyCodec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaffConversationIdempotencyCodecTest {

    private final StaffConversationIdempotencyCodec codec =
            new StaffConversationIdempotencyCodec(new ObjectMapper());

    @Test
    void physicalKeyUsesScopedDigestWithinExistingColumnLimit() {
        UUID tenant = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID community = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID actor = UUID.fromString("33333333-3333-3333-3333-333333333333");
        String key = codec.physicalKey(tenant, community, actor, "same-client-key");

        assertEquals("createStaffConversation:v1:", StaffConversationIdempotencyCodec.KEY_PREFIX);
        assertEquals(27, StaffConversationIdempotencyCodec.KEY_PREFIX.length());
        assertEquals(91, key.length());
        assertTrue(key.matches("createStaffConversation:v1:[0-9a-f]{64}"));
        assertNotEquals(key, codec.physicalKey(tenant, community, UUID.randomUUID(), "same-client-key"));
        assertNotEquals(key, codec.physicalKey(tenant, community, actor, "different-client-key"));
        assertNotEquals(key, codec.physicalKey(UUID.randomUUID(), community, actor, "same-client-key"));
        assertNotEquals(key, codec.physicalKey(tenant, UUID.randomUUID(), actor, "same-client-key"));
    }

    @Test
    void requestFingerprintCoversOwnerUnitChannelAndExactContent() {
        UUID owner = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID unit = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        String original = codec.requestHash(owner, unit, "PHONE", "  原样保留  ");

        assertTrue(original.matches("[0-9a-f]{64}"));
        assertEquals(original, codec.requestHash(owner, unit, "PHONE", "  原样保留  "));
        assertNotEquals(original, codec.requestHash(owner, unit, "WECHAT", "  原样保留  "));
        assertNotEquals(original, codec.requestHash(owner, unit, "PHONE", "原样保留"));
        assertNotEquals(original, codec.requestHash(owner, null, "PHONE", "  原样保留  "));
    }
}
