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
    public UUID insert(UUID tenant, UUID community, UUID requester, String name, UUID target, long targetVersion, String reason, UUID repairer, Instant expectedAt, UUID previous) {
        UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO approval_request(id,tenant_id,community_id,action_type,target_type,target_id,target_summary,target_version,status,risk_level,requester_id,requester_name,reason,payload,previous_request_id,expires_at) VALUES(?,?,?,?,?,?,?,?, 'PENDING','L2',?,?,?,?::jsonb,?,NOW()+INTERVAL '24 hours')", id, tenant, community, "WORK_ORDER_ASSIGNMENT", "workOrder", target, "工单派单申请", targetVersion, requester, name, reason, "{\"repairerId\":\"" + repairer + "\",\"expectedCompletionAt\":\"" + expectedAt + "\"}", previous); return id;
    }
    public Optional<ApprovalDtos.ApprovalRequestResponse> find(UUID tenant, UUID id) { return jdbc.query("SELECT * FROM approval_request WHERE tenant_id=? AND id=?", (rs,n) -> map(rs), tenant,id).stream().findFirst(); }
    public List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenant, String status, UUID requester, long offset, int limit) { String sql="SELECT * FROM approval_request WHERE tenant_id=?"; if(status!=null)sql+=" AND status=?"; if(requester!=null)sql+=" AND requester_id=?"; sql+=" ORDER BY created_at DESC LIMIT ? OFFSET ?"; Object[] p=requester==null?(status==null?new Object[]{tenant,limit,offset}:new Object[]{tenant,status,limit,offset}):(status==null?new Object[]{tenant,requester,limit,offset}:new Object[]{tenant,status,requester,limit,offset}); return jdbc.query(sql,(rs,n)->map(rs),p); }
    public long count(UUID tenant, String status, UUID requester) { String sql="SELECT count(*) FROM approval_request WHERE tenant_id=?"; if(status!=null)sql+=" AND status=?"; if(requester!=null)sql+=" AND requester_id=?"; Object[] p=requester==null?(status==null?new Object[]{tenant}:new Object[]{tenant,status}):(status==null?new Object[]{tenant,requester}:new Object[]{tenant,status,requester}); Long n=jdbc.queryForObject(sql,Long.class,p); return n==null?0:n; }
    public int decide(UUID tenant, UUID id, long version, String from, String to, UUID actorId, String actorName, String comment) { return jdbc.update("UPDATE approval_request SET status=?,comment=?,decided_by_id=?,decided_by_name=?,decided_at=NOW(),updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status=? AND version=?",to,comment,actorId,actorName,tenant,id,from,version); }
    public int expire(UUID tenant, Instant now) { return jdbc.update("UPDATE approval_request SET status='EXPIRED',updated_at=NOW(),version=version+1 WHERE tenant_id=? AND status='PENDING' AND expires_at<?",tenant,Timestamp.from(now)); }
    private ApprovalDtos.ApprovalRequestResponse map(java.sql.ResultSet r) throws java.sql.SQLException { return new ApprovalDtos.ApprovalRequestResponse(r.getObject("id",UUID.class),r.getString("action_type"),r.getString("target_type"),r.getObject("target_id",UUID.class),r.getString("target_summary"),String.valueOf(r.getLong("target_version")),r.getString("status"),r.getString("risk_level"),r.getBoolean("requires_role003"),r.getObject("requester_id",UUID.class),r.getString("requester_name"),r.getString("reason"),r.getString("expected_side_effects"),r.getString("comment"),r.getObject("agent_run_id",UUID.class),r.getObject("previous_request_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getObject("decided_by_id",UUID.class),r.getString("decided_by_name"),r.getTimestamp("decided_at")==null?null:r.getTimestamp("decided_at").toInstant(),String.valueOf(r.getLong("version"))); }
}
