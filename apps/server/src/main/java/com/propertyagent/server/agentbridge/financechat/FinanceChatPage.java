package com.propertyagent.server.agentbridge.financechat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

record FinanceChatPage(int limit, Boundary before) {
    static final UUID LIST = new UUID(0, 0);
    private static final int CURSOR_BYTES = 45;

    record Boundary(Instant time, UUID id) {
        OffsetDateTime sqlTime() {
            return time.atOffset(ZoneOffset.UTC);
        }

        String encode(UUID collection) {
            var bytes = ByteBuffer.allocate(CURSOR_BYTES).put((byte) 1);
            bytes.putLong(collection.getMostSignificantBits()).putLong(collection.getLeastSignificantBits());
            bytes.putLong(time.getEpochSecond()).putInt(time.getNano());
            bytes.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array());
        }
    }

    static FinanceChatPage from(Integer limit, String cursor, UUID collection) {
        int size = limit == null ? 10 : limit;
        if (size < 1 || size > 50) throw FinanceChatCommand.invalid();
        if (cursor == null) return new FinanceChatPage(size, null);
        try {
            if (!cursor.matches("[A-Za-z0-9_-]{60}")) throw new IllegalArgumentException();
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(cursor));
            if (bytes.get() != 1 || !new UUID(bytes.getLong(), bytes.getLong()).equals(collection))
                throw new IllegalArgumentException();
            long unix = bytes.getLong();
            int nanos = bytes.getInt();
            if (unix < 0 || unix >= 253402300800L || nanos < 0 || nanos >= 1000000000)
                throw new IllegalArgumentException();
            var boundary = new Boundary(Instant.ofEpochSecond(unix, nanos), new UUID(bytes.getLong(), bytes.getLong()));
            return new FinanceChatPage(size, boundary);
        } catch (IllegalArgumentException malformed) {
            throw FinanceChatCommand.invalid();
        }
    }
}
