package com.propertyagent.server.collection.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴模块幂等记录访问（通用 idempotency_record，System Design §9.1）。
 *
 * <p>与 billing/workorder 等模块各自持有本地实现一致，避免跨模块引用内部仓库；
 * 调用前必须已设置 app.tenant_id（表启用 FORCE RLS）。</p>
 */
@Repository
public class CollectionIdempotencyRepository {

    private final JdbcTemplate jdbc;

    public CollectionIdempotencyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 领取幂等键；首次或已过期返回 true，仍在有效期内返回 false。 */
    public boolean tryClaim(UUID tenantId, String key, String requestHash, Instant now) {
        return jdbc.update("""
                INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at)
                VALUES (?, ?, ?, 'RUNNING', ?, ?)
                ON CONFLICT (tenant_id,key) DO UPDATE
                   SET request_hash=EXCLUDED.request_hash,
                       response=NULL,
                       status='RUNNING',
                       created_at=EXCLUDED.created_at,
                       expires_at=EXCLUDED.expires_at
                 WHERE idempotency_record.expires_at <= EXCLUDED.created_at
                """, tenantId, key, requestHash, Timestamp.from(now),
                Timestamp.from(now.plusSeconds(86400))) == 1;
    }

    public Optional<Row> find(UUID tenantId, String key) {
        return jdbc.query("""
                SELECT request_hash,response::text,status FROM idempotency_record
                 WHERE tenant_id=? AND key=? LIMIT 1
                """, (rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3)),
                tenantId, key).stream().findFirst();
    }

    public void complete(UUID tenantId, String key, String response) {
        jdbc.update("""
                UPDATE idempotency_record SET response=?::jsonb,status='COMPLETED'
                 WHERE tenant_id=? AND key=? AND status='RUNNING'
                """, response, tenantId, key);
    }

    public record Row(String requestHash, String response, String status) { }
}
