package com.propertyagent.server.approval.repository;

import com.propertyagent.server.approval.dto.ApprovalDtos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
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
    public List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenant, String status, UUID requester, List<Boolean> financeList, boolean mine, long offset, int limit) {
        String sql = "SELECT * FROM approval_request WHERE tenant_id=?";
        var p = new java.util.ArrayList<Object>();
        p.add(tenant);
        if (status != null) { sql += " AND status=?"; p.add(status); }
        if (mine && requester != null && !financeList.isEmpty()) {
            // OR: 我发起的 + 角色对应的审批
            String placeholders = String.join(",", financeList.stream().map(f -> "?").toList());
            sql += " AND (requester_id=? OR requires_role003 IN (" + placeholders + "))";
            p.add(requester);
            p.addAll(financeList);
        } else if (requester != null) {
            sql += " AND requester_id=?";
            p.add(requester);
        }
        if (!financeList.isEmpty() && !(mine && requester != null)) {
            if (financeList.size() == 1) {
                sql += " AND requires_role003=?";
                p.add(financeList.get(0));
            } else {
                sql += " AND requires_role003 IN (?,?)";
                p.add(financeList.get(0));
                p.add(financeList.get(1));
            }
        }
        sql += " ORDER BY created_at DESC LIMIT ? OFFSET ?";
        p.add(limit); p.add(offset);
        return jdbc.query(sql, (rs, n) -> map(rs), p.toArray());
    }
    public List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenant, String status, List<String> orConditions, List<Object> orParams, long offset, int limit) {
        String sql = "SELECT * FROM approval_request WHERE tenant_id=?";
        var p = new java.util.ArrayList<Object>();
        p.add(tenant);
        if (status != null) { sql += " AND status=?"; p.add(status); }
        if (!orConditions.isEmpty()) {
            sql += " AND (" + String.join(" OR ", orConditions) + ")";
            p.addAll(orParams);
        }
        sql += " ORDER BY created_at DESC LIMIT ? OFFSET ?";
        p.add(limit); p.add(offset);
        return jdbc.query(sql, (rs, n) -> map(rs), p.toArray());
    }
    public long count(UUID tenant, String status, UUID requester, List<Boolean> financeList, boolean mine) {
        String sql = "SELECT count(*) FROM approval_request WHERE tenant_id=?";
        var p = new java.util.ArrayList<Object>();
        p.add(tenant);
        if (status != null) { sql += " AND status=?"; p.add(status); }
        if (mine && requester != null && !financeList.isEmpty()) {
            String placeholders = String.join(",", financeList.stream().map(f -> "?").toList());
            sql += " AND (requester_id=? OR requires_role003 IN (" + placeholders + "))";
            p.add(requester);
            p.addAll(financeList);
        } else if (requester != null) {
            sql += " AND requester_id=?";
            p.add(requester);
        }
        if (!financeList.isEmpty() && !(mine && requester != null)) {
            if (financeList.size() == 1) {
                sql += " AND requires_role003=?";
                p.add(financeList.get(0));
            } else {
                sql += " AND requires_role003 IN (?,?)";
                p.add(financeList.get(0));
                p.add(financeList.get(1));
            }
        }
        Long n = jdbc.queryForObject(sql, Long.class, p.toArray());
        return n == null ? 0 : n;
    }
    public long count(UUID tenant, String status, List<String> orConditions, List<Object> orParams) {
        String sql = "SELECT count(*) FROM approval_request WHERE tenant_id=?";
        var p = new java.util.ArrayList<Object>();
        p.add(tenant);
        if (status != null) { sql += " AND status=?"; p.add(status); }
        if (!orConditions.isEmpty()) {
            sql += " AND (" + String.join(" OR ", orConditions) + ")";
            p.addAll(orParams);
        }
        Long n = jdbc.queryForObject(sql, Long.class, p.toArray());
        return n == null ? 0 : n;
    }
    public int decide(UUID tenant, UUID id, long version, String from, String to, UUID actorId, String actorName, String comment) { return jdbc.update("UPDATE approval_request SET status=?,comment=?,decided_by_id=?,decided_by_name=?,decided_at=NOW(),updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status=? AND version=?",to,comment,actorId,actorName,tenant,id,from,version); }
    public int expireOne(UUID tenant, UUID community, UUID id, Instant now) { return jdbc.update("UPDATE approval_request SET status='EXPIRED',updated_at=NOW(),version=version+1 WHERE tenant_id=? AND community_id=? AND id=? AND status='PENDING' AND expires_at<=?",tenant,community,id,Timestamp.from(now)); }
    public int invalidatePending(UUID tenant, UUID community, UUID target, String reason) { return jdbc.update("UPDATE approval_request SET status='INVALIDATED',comment=?,updated_at=NOW(),version=version+1 WHERE tenant_id=? AND community_id=? AND target_type='workOrder' AND target_id=? AND status='PENDING'",reason,tenant,community,target); }
    public int invalidateOne(UUID tenant, UUID id, long version, String reason) { return jdbc.update("UPDATE approval_request SET status='INVALIDATED',comment=?,updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status='PENDING' AND version=?",reason,tenant,id,version); }
    public String payloadJson(UUID tenant, UUID id) { return jdbc.queryForObject("SELECT payload::text FROM approval_request WHERE tenant_id=? AND id=?",String.class,tenant,id); }
    private ApprovalDtos.ApprovalRequestResponse map(java.sql.ResultSet r) throws java.sql.SQLException { return new ApprovalDtos.ApprovalRequestResponse(r.getObject("id",UUID.class),r.getString("action_type"),r.getString("target_type"),r.getObject("target_id",UUID.class),r.getString("target_summary"),String.valueOf(r.getLong("target_version")),r.getString("status"),r.getString("risk_level"),r.getBoolean("requires_role003"),r.getObject("requester_id",UUID.class),r.getString("requester_name"),r.getString("reason"),r.getString("expected_side_effects"),r.getString("comment"),r.getObject("agent_run_id",UUID.class),r.getObject("previous_request_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getObject("decided_by_id",UUID.class),r.getString("decided_by_name"),r.getTimestamp("decided_at")==null?null:r.getTimestamp("decided_at").toInstant(),String.valueOf(r.getLong("version"))); }
}
