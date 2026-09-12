package com.propertyagent.server.collection.application;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.util.UUID;

/** 串行化同一 Tenant/Unit 的争议边界与催缴副作用。 */
@Component
public class CollectionUnitLockService {

    private static final long LOCK_NAMESPACE = 0x434F4C4C454354L;

    private final JdbcTemplate jdbc;

    public CollectionUnitLockService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 锁持有到当前数据库事务结束；调用方必须处于事务中。 */
    public void lock(UUID tenantId, UUID unitId) {
        long key = LOCK_NAMESPACE
                ^ tenantId.getMostSignificantBits()
                ^ Long.rotateLeft(tenantId.getLeastSignificantBits(), 11)
                ^ Long.rotateLeft(unitId.getMostSignificantBits(), 29)
                ^ Long.rotateLeft(unitId.getLeastSignificantBits(), 47);
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT pg_advisory_xact_lock(?)")) {
                statement.setLong(1, key);
                statement.execute();
            }
            return null;
        });
    }
}
