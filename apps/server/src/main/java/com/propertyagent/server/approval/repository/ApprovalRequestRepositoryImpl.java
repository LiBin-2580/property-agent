package com.propertyagent.server.approval.repository;

import com.propertyagent.server.approval.dto.ApprovalDtos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ApprovalRequestRepositoryImpl implements ApprovalRequestRepository {
    private final JdbcTemplate jdbc;
    public ApprovalRequestRepositoryImpl(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public UUID insert(UUID tenant, UUID community, UUID requester, String name, UUID target,
            long targetVersion, String targetSummary, String reason, String expectedSideEffects,
            String payloadJson, UUID previous, Instant expiresAt) {
        UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO approval_request(id,tenant_id,community_id,action_type,target_type,target_id,target_summary,target_version,status,risk_level,requester_id,requester_name,reason,expected_side_effects,payload,previous_request_id,expires_at) VALUES(?,?,?,?,?,?,?,?, 'PENDING','L2',?,?,?,?,?::jsonb,?,?)", id, tenant, community, "WORK_ORDER_ASSIGNMENT", "workOrder", target, targetSummary, targetVersion, requester, name, reason, expectedSideEffects, payloadJson, previous, Timestamp.from(expiresAt)); return id;
    }
    public UUID insertWithActionType(UUID tenant, UUID community, UUID requester, String name,
            String requesterType,
            String actionType, String targetType, UUID target, long targetVersion,
            String targetSummary, String reason,
            String expectedSideEffects, String payloadJson, UUID previous, Instant expiresAt,
            boolean requiresRole003) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO approval_request(id,tenant_id,community_id,action_type,target_type,target_id,target_summary,target_version,status,risk_level,requires_role003,requester_id,requester_name,requester_type,reason,expected_side_effects,payload,previous_request_id,expires_at) VALUES(?,?,?,?,?,?,?,?, 'PENDING','L2',?,?,?,?,?,?,?::jsonb,?,?)",
                id, tenant, community, actionType, targetType, target, targetSummary, targetVersion,
                requiresRole003, requester, name, requesterType, reason, expectedSideEffects, payloadJson, previous,
                Timestamp.from(expiresAt));
        return id;
    }
    public Optional<ApprovalDtos.ApprovalRequestResponse> find(UUID tenant, UUID id) { return jdbc.query("SELECT * FROM approval_request WHERE tenant_id=? AND id=?", (rs,n) -> map(rs), tenant,id).stream().findFirst(); }
    public Optional<ApprovalDtos.ApprovalRequestResponse> findForUpdate(UUID tenant, UUID id) { return jdbc.query("SELECT * FROM approval_request WHERE tenant_id=? AND id=? FOR UPDATE", (rs,n) -> map(rs), tenant,id).stream().findFirst(); }
    @Override
    public List<ApprovalDtos.ApprovalRequestResponse> list(ReadFilter filter, long offset, int limit) {
        var query = filteredRead(filter);
        var args = new ArrayList<>(query.parameters());
        args.add(limit);
        args.add(offset);
        return jdbc.query("SELECT *" + query.from() + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, n) -> map(rs), args.toArray());
    }

    @Override
    public ApprovalDtos.ApprovalRiskCounts countByRisk(ReadFilter filter) {
        var query = filteredRead(filter);
        String select = """
                SELECT count(*) FILTER (WHERE risk_level = 'L1') AS l1,
                       count(*) FILTER (WHERE risk_level = 'L2') AS l2,
                       count(*) FILTER (WHERE risk_level = 'L3') AS l3
                """;
        return jdbc.queryForObject(select + query.from(),
                (rs, n) -> new ApprovalDtos.ApprovalRiskCounts(rs.getLong("l1"), rs.getLong("l2"), rs.getLong("l3")),
                query.parameters().toArray());
    }

    @Override
    public long count(ReadFilter filter) {
        var query = filteredRead(filter);
        Long count = jdbc.queryForObject("SELECT count(*)" + query.from(), Long.class, query.parameters().toArray());
        return count == null ? 0 : count;
    }

    @Override
    public Optional<ActivitySnapshot> findActivity(UUID tenantId, UUID communityId, UUID id) {
        return jdbc.query("""
                SELECT requires_role003, requester_id, requester_name, created_at,
                       status, decided_by_name, decided_at, updated_at
                  FROM approval_request
                 WHERE tenant_id = ? AND community_id = ? AND id = ?
                """, (rs, n) -> {
            Timestamp decidedAt = rs.getTimestamp("decided_at");
            return new ActivitySnapshot(rs.getBoolean("requires_role003"), rs.getObject("requester_id", UUID.class),
                    rs.getString("requester_name"), rs.getTimestamp("created_at").toInstant(),
                    rs.getString("status"), rs.getString("decided_by_name"),
                    decidedAt == null ? null : decidedAt.toInstant(), rs.getTimestamp("updated_at").toInstant());
        }, tenantId, communityId, id).stream().findFirst();
    }

    private FilteredRead filteredRead(ReadFilter filter) {
        var from = new StringBuilder(" FROM approval_request WHERE tenant_id = ? AND community_id = ?");
        var args = new ArrayList<Object>();
        args.add(filter.tenantId());
        args.add(filter.communityId());
        if (filter.visibilityConditions().isEmpty()) {
            from.append(" AND FALSE");
        } else {
            from.append(" AND (").append(String.join(" OR ", filter.visibilityConditions())).append(")");
            args.addAll(filter.visibilityParameters());
        }
        if (filter.status() != null) {
            from.append(" AND status = ?");
            args.add(filter.status());
        }
        if (filter.createdFrom() != null) {
            from.append(" AND created_at >= ?");
            args.add(Timestamp.from(filter.createdFrom()));
        }
        if (filter.createdBefore() != null) {
            from.append(" AND created_at < ?");
            args.add(Timestamp.from(filter.createdBefore()));
        }
        if (filter.riskLevel() != null) {
            from.append(" AND risk_level = ?");
            args.add(filter.riskLevel());
        }
        return new FilteredRead(from.toString(), args);
    }

    private record FilteredRead(String from, List<Object> parameters) { }
    public int decide(UUID tenant, UUID id, long version, String from, String to, UUID actorId, String actorName, String comment) { return jdbc.update("UPDATE approval_request SET status=?,comment=?,decided_by_id=?,decided_by_name=?,decided_at=NOW(),updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status=? AND version=?",to,comment,actorId,actorName,tenant,id,from,version); }
    public int expireOne(UUID tenant, UUID community, UUID id, Instant now) { return jdbc.update("UPDATE approval_request SET status='EXPIRED',updated_at=NOW(),version=version+1 WHERE tenant_id=? AND community_id=? AND id=? AND status='PENDING' AND expires_at<=?",tenant,community,id,Timestamp.from(now)); }
    public int invalidatePending(UUID tenant, UUID community, UUID target, String reason) { return jdbc.update("UPDATE approval_request SET status='INVALIDATED',comment=?,updated_at=NOW(),version=version+1 WHERE tenant_id=? AND community_id=? AND target_type='workOrder' AND target_id=? AND status='PENDING'",reason,tenant,community,target); }
    public int invalidateOne(UUID tenant, UUID id, long version, String reason) { return jdbc.update("UPDATE approval_request SET status='INVALIDATED',comment=?,updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status='PENDING' AND version=?",reason,tenant,id,version); }
    public String payloadJson(UUID tenant, UUID id) { return jdbc.queryForObject("SELECT payload::text FROM approval_request WHERE tenant_id=? AND id=?",String.class,tenant,id); }
    private ApprovalDtos.ApprovalRequestResponse map(java.sql.ResultSet r) throws java.sql.SQLException { return new ApprovalDtos.ApprovalRequestResponse(r.getObject("id",UUID.class),r.getString("action_type"),r.getString("target_type"),r.getObject("target_id",UUID.class),r.getString("target_summary"),String.valueOf(r.getLong("target_version")),r.getString("status"),r.getString("risk_level"),r.getBoolean("requires_role003"),r.getObject("requester_id",UUID.class),r.getString("requester_name"),r.getString("reason"),r.getString("expected_side_effects"),r.getString("comment"),r.getObject("agent_run_id",UUID.class),r.getObject("previous_request_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getObject("decided_by_id",UUID.class),r.getString("decided_by_name"),r.getTimestamp("decided_at")==null?null:r.getTimestamp("decided_at").toInstant(),String.valueOf(r.getLong("version"))); }
}
