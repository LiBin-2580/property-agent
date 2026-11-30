package com.propertyagent.server.workorder.repository;

import com.propertyagent.server.workorder.domain.WorkOrder;
import com.propertyagent.server.workorder.domain.WorkOrderAssignment;
import com.propertyagent.server.workorder.domain.WorkOrderAttachment;
import com.propertyagent.server.workorder.domain.WorkOrderEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * workorder JdbcTemplate 仓库（M5-1 创建/列表/详情/附件/事件）。
 *
 * <p>模块边界：本类只查询和写入 workorder 自有表。房屋、楼栋、业主和维修人员
 * 的筛选与展示数据必须先由公开的 {@code property.api}/{@code identity.api} 查询端口解析，
 * 禁止在 SQL 层跨模块 JOIN。</p>
 */
@Repository
public class WorkOrderRepository {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public WorkOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public void activateContext(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
    }

    // ── work_order ──

    public boolean hasPendingAssignment(UUID tenantId, UUID communityId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM work_order
                  WHERE tenant_id=? AND community_id=? AND status='PENDING_ASSIGNMENT')
                """, Boolean.class, tenantId, communityId));
    }

    public void insertWorkOrder(WorkOrder wo) {
        jdbc.update("""
                INSERT INTO work_order
                  (id, tenant_id, community_id, unit_id, no, category, description, contact_phone,
                   status, risk_level, assigned_repairer_id, recommended_repairer_id, recommendation_reason,
                   classification_confidence, l3_reason, classified_at, expected_completion_at,
                   cancel_requested, cancel_request_reason, reject_reason, owner_feedback,
                   owner_feedback_satisfied, reopen_requested, reopen_requested_at,
                   closed_without_owner_confirmation, completed_at, version, created_at, updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?)
                """,
                wo.getId(), wo.getTenantId(), wo.getCommunityId(), wo.getUnitId(),
                wo.getNo(), wo.getCategory(), wo.getDescription(), wo.getContactPhone(),
                wo.getStatus(), wo.getRiskLevel(), wo.getAssignedRepairerId(),
                wo.getRecommendedRepairerId(), wo.getRecommendationReason(),
                wo.getClassificationConfidence(), wo.getL3Reason(), timestamp(wo.getClassifiedAt()),
                timestamp(wo.getExpectedCompletionAt()), wo.isCancelRequested(),
                wo.getCancelRequestReason(), wo.getRejectReason(), wo.getOwnerFeedback(),
                wo.getOwnerFeedbackSatisfied(), wo.isReopenRequested(), timestamp(wo.getReopenRequestedAt()),
                wo.isClosedWithoutOwnerConfirmation(), timestamp(wo.getCompletedAt()),
                timestamp(wo.getCreatedAt()), timestamp(wo.getUpdatedAt()));
    }

    public Optional<WorkOrder> findWorkOrder(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM work_order WHERE tenant_id=? AND id=? LIMIT 1",
                WorkOrderRepository::mapWorkOrder, tenantId, id).stream().findFirst();
    }

    /** Serialize attachment capacity checks and assignment changes for one order. */
    public Optional<WorkOrder> findWorkOrderForUpdate(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM work_order WHERE tenant_id=? AND id=? FOR UPDATE",
                WorkOrderRepository::mapWorkOrder, tenantId, id).stream().findFirst();
    }

    public record TimeoutCandidate(UUID id, UUID tenantId, UUID communityId, String status,
                                   Instant occurredAt, String occurrenceKey, int acceptanceMinutes, int inspectionHours) {}

    /** Selects only the current tenant/community; worker must establish RLS first. */
    public List<TimeoutCandidate> findTimeoutCandidates(Instant now) {
        return jdbc.query("""
                SELECT w.id,w.tenant_id,w.community_id,w.status,
                       CASE WHEN w.status='PENDING_ACCEPTANCE' THEN a.assigned_at
                            WHEN w.status='IN_PROGRESS' THEN w.expected_completion_at
                            ELSE w.completed_at END occurred_at,
                       CASE WHEN w.status='PENDING_ACCEPTANCE' THEN 'assignment:'||a.id::text
                            WHEN w.status='IN_PROGRESS' THEN 'expected:'||w.expected_completion_at::text
                            ELSE 'completion:'||w.completed_at::text END occurrence_key,
                       COALESCE(s.acceptance_timeout_minutes,30) acceptance_minutes, COALESCE(s.inspection_timeout_hours,24) inspection_hours
                  FROM work_order w
                  LEFT JOIN LATERAL (SELECT id,assigned_at FROM work_order_assignment
                    WHERE work_order_id=w.id AND status='ASSIGNED' ORDER BY assigned_at DESC LIMIT 1) a ON true
                  LEFT JOIN work_order_timeout_settings s ON s.tenant_id=w.tenant_id AND s.community_id=w.community_id
                    AND s.work_order_id=w.id
                 WHERE w.status IN ('PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION')
                   AND ((w.status='PENDING_ACCEPTANCE' AND a.assigned_at IS NOT NULL AND a.assigned_at + (COALESCE(s.acceptance_timeout_minutes,30) * interval '1 minute') <= ?)
                     OR (w.status='IN_PROGRESS' AND w.expected_completion_at IS NOT NULL AND w.expected_completion_at <= ?)
                     OR (w.status='PENDING_INSPECTION' AND w.completed_at IS NOT NULL AND w.completed_at + (COALESCE(s.inspection_timeout_hours,24) * interval '1 hour') <= ?))
                """, (rs,n)->new TimeoutCandidate(rs.getObject("id",UUID.class),rs.getObject("tenant_id",UUID.class),rs.getObject("community_id",UUID.class),rs.getString("status"),instant(rs,"occurred_at"),rs.getString("occurrence_key"),rs.getInt("acceptance_minutes"),rs.getInt("inspection_hours")), timestamp(now),timestamp(now),timestamp(now));
    }

    public int cancelWorkOrder(UUID tenantId, UUID id, long version, String reason) {
        return jdbc.update("UPDATE work_order SET status='CANCELLED', cancel_request_reason=?, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND version=?",
                reason, tenantId, id, version);
    }

    public int requestOwnerCancellation(UUID tenantId, UUID id, long version, String reason) {
        return jdbc.update("""
                UPDATE work_order
                   SET cancel_requested=TRUE, cancel_request_reason=?, updated_at=NOW(), version=version+1
                 WHERE tenant_id=? AND id=? AND version=? AND cancel_requested=FALSE
                   AND status IN ('PENDING_INFO','PENDING_ASSIGNMENT','PENDING_ACCEPTANCE')
                """, reason, tenantId, id, version);
    }

    public int rejectWorkOrder(UUID tenantId, UUID id, long version, String reason) {
        return jdbc.update("UPDATE work_order SET status='REJECTED', reject_reason=?, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND version=?",
                reason, tenantId, id, version);
    }

    public int setExpectedCompletion(UUID tenantId, UUID id, long version, Instant expectedAt) {
        return jdbc.update("UPDATE work_order SET expected_completion_at=?, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND version=?",
                timestamp(expectedAt), tenantId, id, version);
    }

    public Optional<WorkOrderAttachment> findAttachment(UUID tenantId, UUID attachmentId) {
        return jdbc.query("SELECT * FROM work_order_attachment WHERE tenant_id=? AND id=? LIMIT 1",
                WorkOrderRepository::mapAttachment, tenantId, attachmentId).stream().findFirst();
    }

    public List<WorkOrder> listWorkOrders(UUID tenantId, String status, String riskLevel, List<UUID> filterUnitIds, String keyword, List<UUID> keywordUnitIds,
                                           long offset, int limit) {
        Query q = workOrderQuery(tenantId, status, riskLevel, filterUnitIds, keyword, keywordUnitIds);
        q.sql().append(" ORDER BY updated_at DESC LIMIT :limit OFFSET :offset");
        q.params().addValue("limit", limit).addValue("offset", offset);
        return namedJdbc.query(q.sql().toString(), q.params(), WorkOrderRepository::mapWorkOrder);
    }

    public long countWorkOrders(UUID tenantId, String status, String riskLevel, List<UUID> filterUnitIds, String keyword, List<UUID> keywordUnitIds) {
        Query q = workOrderQuery(tenantId, status, riskLevel, filterUnitIds, keyword, keywordUnitIds);
        q.sql().replace(0, q.sql().length(),
                q.sql().toString().replaceFirst("SELECT \\*", "SELECT count(*)"));
        Long value = namedJdbc.queryForObject(q.sql().toString(), q.params(), Long.class);
        return value == null ? 0 : value;
    }

    public record DailyCreatedCount(LocalDate date, long count) { }
    public record WorkOrderSlaCounts(long overdueCount, long incompleteTimeFactCount) { }

    public Map<LocalDate, Long> countDailyCreated(UUID tenantId, UUID communityId,
            Instant startInclusive, Instant endExclusive) {
        return jdbc.query("""
                SELECT (created_at AT TIME ZONE 'Asia/Shanghai')::date AS local_day, count(*) AS item_count
                  FROM work_order
                 WHERE tenant_id=? AND community_id=? AND created_at>=? AND created_at<?
                 GROUP BY local_day
                 ORDER BY local_day
                """, (rs, rowNum) -> new DailyCreatedCount(
                        rs.getDate("local_day").toLocalDate(), rs.getLong("item_count")),
                tenantId, communityId, timestamp(startInclusive), timestamp(endExclusive))
                .stream().collect(Collectors.toMap(DailyCreatedCount::date, DailyCreatedCount::count));
    }

    public WorkOrderSlaCounts countCurrentSla(UUID tenantId, UUID communityId, Instant asOf) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE
                         (w.status='PENDING_ACCEPTANCE' AND EXISTS (
                           SELECT 1 FROM work_order_assignment a
                            WHERE a.tenant_id=w.tenant_id AND a.community_id=w.community_id
                              AND a.work_order_id=w.id AND a.status='ASSIGNED' AND a.assigned_at IS NOT NULL
                              AND a.assigned_at + (COALESCE(s_override.acceptance_timeout_minutes,
                                  s_default.acceptance_timeout_minutes, 30) * interval '1 minute') <= ?))
                         OR (w.status='IN_PROGRESS' AND w.expected_completion_at IS NOT NULL
                             AND w.expected_completion_at <= ?)
                         OR (w.status='PENDING_INSPECTION' AND w.completed_at IS NOT NULL
                             AND w.completed_at + (COALESCE(s_override.inspection_timeout_hours,
                                 s_default.inspection_timeout_hours, 24) * interval '1 hour') <= ?)
                       ) AS overdue_count,
                       count(*) FILTER (WHERE
                         (w.status='PENDING_ACCEPTANCE' AND NOT EXISTS (
                           SELECT 1 FROM work_order_assignment a
                            WHERE a.tenant_id=w.tenant_id AND a.community_id=w.community_id
                              AND a.work_order_id=w.id AND a.status='ASSIGNED' AND a.assigned_at IS NOT NULL))
                         OR (w.status='IN_PROGRESS' AND w.expected_completion_at IS NULL)
                         OR (w.status='PENDING_INSPECTION' AND w.completed_at IS NULL)
                       ) AS incomplete_count
                  FROM work_order w
                  LEFT JOIN work_order_timeout_settings s_default
                    ON s_default.tenant_id=w.tenant_id AND s_default.community_id=w.community_id
                   AND s_default.work_order_id IS NULL
                  LEFT JOIN work_order_timeout_settings s_override
                    ON s_override.tenant_id=w.tenant_id AND s_override.community_id=w.community_id
                   AND s_override.work_order_id=w.id
                 WHERE w.tenant_id=? AND w.community_id=?
                   AND w.status IN ('PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION')
                """, (rs, rowNum) -> new WorkOrderSlaCounts(
                        rs.getLong("overdue_count"), rs.getLong("incomplete_count")),
                timestamp(asOf), timestamp(asOf), timestamp(asOf), tenantId, communityId);
    }

    public List<WorkOrder> listOwnerWorkOrders(UUID tenantId, List<UUID> unitIds, String status,
                                                long offset, int limit) {
        if (unitIds.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder(
                "SELECT * FROM work_order WHERE tenant_id=:tenantId AND unit_id IN (:unitIds)");
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("unitIds", unitIds).addValue("offset", offset).addValue("limit", limit);
        if (status != null) {
            sql.append(" AND status=:status");
            params.addValue("status", status);
        }
        sql.append(" ORDER BY updated_at DESC LIMIT :limit OFFSET :offset");
        return namedJdbc.query(sql.toString(), params, WorkOrderRepository::mapWorkOrder);
    }

    public long countOwnerWorkOrders(UUID tenantId, List<UUID> unitIds, String status) {
        if (unitIds.isEmpty()) return 0;
        StringBuilder sql = new StringBuilder(
                "SELECT count(*) FROM work_order WHERE tenant_id=:tenantId AND unit_id IN (:unitIds)");
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("unitIds", unitIds);
        if (status != null) {
            sql.append(" AND status=:status");
            params.addValue("status", status);
        }
        Long value = namedJdbc.queryForObject(sql.toString(), params, Long.class);
        return value == null ? 0 : value;
    }

    public List<WorkOrder> listRepairWorkOrders(UUID tenantId, UUID repairerId, String status, long offset, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM work_order WHERE tenant_id=:tenantId AND assigned_repairer_id=:repairerId");
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId).addValue("repairerId", repairerId)
                .addValue("offset", offset).addValue("limit", limit);
        if (status != null) { sql.append(" AND status=:status"); params.addValue("status", status); }
        sql.append(" ORDER BY updated_at DESC LIMIT :limit OFFSET :offset");
        return namedJdbc.query(sql.toString(), params, WorkOrderRepository::mapWorkOrder);
    }

    public long countRepairWorkOrders(UUID tenantId, UUID repairerId, String status) {
        String sql = "SELECT count(*) FROM work_order WHERE tenant_id=:tenantId AND assigned_repairer_id=:repairerId";
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId).addValue("repairerId", repairerId);
        if (status != null) { sql += " AND status=:status"; params.addValue("status", status); }
        Long value = namedJdbc.queryForObject(sql, params, Long.class);
        return value == null ? 0 : value;
    }

    public int updateRepairStatus(UUID tenantId, UUID id, UUID repairerId, String from, String to, long version, Instant completedAt, boolean clearRepairer) {
        return jdbc.update("UPDATE work_order SET status=?, assigned_repairer_id=CASE WHEN ? THEN NULL ELSE assigned_repairer_id END, completed_at=?, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND assigned_repairer_id=? AND status=? AND version=?",
                to, clearRepairer, timestamp(completedAt), tenantId, id, repairerId, from, version);
    }

    public int updateInspection(UUID tenantId, UUID id, String from, String to, long version, boolean closedWithoutOwnerConfirmation) {
        return jdbc.update("UPDATE work_order SET status=?, closed_without_owner_confirmation=?, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND status=? AND version=?",
                to, closedWithoutOwnerConfirmation, tenantId, id, from, version);
    }

    public int updateOwnerFeedback(UUID tenantId, UUID id, String feedback, boolean satisfied, long version) {
        return jdbc.update("UPDATE work_order SET owner_feedback=?, owner_feedback_satisfied=?, reopen_requested=?, reopen_requested_at=CASE WHEN ? THEN NOW() ELSE NULL END, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND version=?",
                feedback, satisfied, !satisfied, !satisfied, tenantId, id, version);
    }

    public int confirmReopen(UUID tenantId, UUID id, String status, boolean approved, long version) {
        return jdbc.update("UPDATE work_order SET status=CASE WHEN ? THEN 'IN_PROGRESS' ELSE status END, reopen_requested=false, reopen_requested_at=NULL, closed_without_owner_confirmation=CASE WHEN ? THEN false ELSE closed_without_owner_confirmation END, updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND status=? AND version=? AND reopen_requested=true",
                approved, approved, tenantId, id, status, version);
    }

    public void insertAssignment(WorkOrderAssignment a) {
        jdbc.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,assigned_by,reason,assigned_at,status) VALUES(?,?,?,?,?,?,?,?,?,?)",
                a.getId(), a.getTenantId(), a.getCommunityId(), a.getWorkOrderId(), a.getRepairerId(), a.getAssignedByType(), a.getAssignedBy(), a.getReason(), timestamp(a.getAssignedAt()), a.getStatus());
    }

    public int updateCurrentAssignment(UUID tenantId, UUID workOrderId, UUID repairerId, String status, String reason) {
        return jdbc.update("UPDATE work_order_assignment SET status=?, accepted_at=CASE WHEN ?='ACCEPTED' THEN NOW() ELSE accepted_at END, rejected_at=CASE WHEN ?='REJECTED' THEN NOW() ELSE rejected_at END, reject_reason=CASE WHEN ?='REJECTED' THEN ? ELSE reject_reason END WHERE tenant_id=? AND work_order_id=? AND repairer_id=? AND status='ASSIGNED'",
                status, status, status, status, reason, tenantId, workOrderId, repairerId);
    }

    public List<WorkOrderAssignment> listAssignments(UUID tenantId, UUID workOrderId) {
        return jdbc.query("SELECT * FROM work_order_assignment WHERE tenant_id=? AND work_order_id=? ORDER BY assigned_at", (rs, row) -> {
            WorkOrderAssignment a = new WorkOrderAssignment(); a.setId(rs.getObject("id", UUID.class)); a.setTenantId(rs.getObject("tenant_id", UUID.class)); a.setCommunityId(rs.getObject("community_id", UUID.class)); a.setWorkOrderId(rs.getObject("work_order_id", UUID.class)); a.setRepairerId(rs.getObject("repairer_id", UUID.class)); a.setAssignedByType(rs.getString("assigned_by_type")); a.setAssignedBy(rs.getObject("assigned_by", UUID.class)); a.setReason(rs.getString("reason")); a.setAssignedAt(instant(rs, "assigned_at")); a.setStatus(rs.getString("status")); a.setAcceptedAt(instant(rs, "accepted_at")); a.setRejectedAt(instant(rs, "rejected_at")); a.setRejectReason(rs.getString("reject_reason")); return a;
        }, tenantId, workOrderId);
    }

    public int assignRepairer(UUID tenantId, UUID id, UUID repairerId, long version, Instant expectedAt) {
        return jdbc.update("UPDATE work_order SET assigned_repairer_id=?, expected_completion_at=?, status='PENDING_ACCEPTANCE', updated_at=NOW(), version=version+1 WHERE tenant_id=? AND id=? AND status='PENDING_ASSIGNMENT' AND version=?",
                repairerId, timestamp(expectedAt), tenantId, id, version);
    }

    public boolean existsByNo(UUID tenantId, String no) {
        Integer value = jdbc.queryForObject(
                "SELECT count(*) FROM work_order WHERE tenant_id=? AND no=?",
                Integer.class, tenantId, no);
        return value != null && value > 0;
    }

    // ── work_order_event ──

    public void insertEvent(WorkOrderEvent event) {
        jdbc.update("""
                INSERT INTO work_order_event
                  (id, tenant_id, community_id, work_order_id, action, from_state, to_state,
                   actor_type, actor_id, actor_name, comment, approval_request_id, occurred_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                event.getId(), event.getTenantId(), event.getCommunityId(), event.getWorkOrderId(),
                event.getAction(), event.getFromState(), event.getToState(),
                event.getActorType(), event.getActorId(), event.getActorName(),
                event.getComment(), event.getApprovalRequestId(), timestamp(event.getOccurredAt()));
    }

    public List<WorkOrderEvent> listEvents(UUID tenantId, UUID workOrderId) {
        return jdbc.query("""
                SELECT * FROM work_order_event
                 WHERE tenant_id=? AND work_order_id=? ORDER BY occurred_at
                """, WorkOrderRepository::mapEvent, tenantId, workOrderId);
    }

    // ── work_order_attachment ──

    public void beginAttachmentReadiness(UUID tenantId, UUID communityId, UUID workOrderId,
            UUID ownerId, Instant deadline) {
        jdbc.update("""
                INSERT INTO work_order_attachment_readiness
                  (tenant_id,community_id,work_order_id,owner_id,deadline_at)
                VALUES (?,?,?,?,?)
                """, tenantId, communityId, workOrderId, ownerId, timestamp(deadline));
    }

    public record PendingAttachments(UUID ownerId, Instant deadline) { }

    public Optional<PendingAttachments> pendingAttachments(UUID tenantId, UUID communityId, UUID workOrderId) {
        return jdbc.query("""
                SELECT owner_id,deadline_at FROM work_order_attachment_readiness
                 WHERE tenant_id=? AND community_id=? AND work_order_id=? AND attachment_ids IS NULL
                """, (rs, n) -> new PendingAttachments(rs.getObject("owner_id", UUID.class),
                        instant(rs, "deadline_at")), tenantId, communityId, workOrderId).stream().findFirst();
    }

    public boolean resolveAttachmentReadiness(UUID tenantId, UUID communityId, UUID workOrderId,
            List<UUID> attachmentIds) {
        String array = attachmentIds.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
        return jdbc.update("""
                UPDATE work_order_attachment_readiness SET attachment_ids=CAST(? AS uuid[])
                 WHERE tenant_id=? AND community_id=? AND work_order_id=? AND attachment_ids IS NULL
                """, array, tenantId, communityId, workOrderId) == 1;
    }

    public List<UUID> resolvedAttachmentIds(UUID tenantId, UUID communityId, UUID workOrderId) {
        return jdbc.query("""
                SELECT selected.id FROM work_order_attachment_readiness
                CROSS JOIN LATERAL unnest(attachment_ids) WITH ORDINALITY AS selected(id, position)
                 WHERE tenant_id=? AND community_id=? AND work_order_id=? ORDER BY selected.position
                """, (rs, n) -> rs.getObject(1, UUID.class), tenantId, communityId, workOrderId);
    }

    public void insertAttachment(WorkOrderAttachment att) {
        jdbc.update("""
                INSERT INTO work_order_attachment
                  (id, tenant_id, community_id, work_order_id, object_key, file_name,
                   mime_type, size_bytes, uploaded_by, uploaded_at)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,
                att.getId(), att.getTenantId(), att.getCommunityId(), att.getWorkOrderId(),
                att.getObjectKey(), att.getFileName(), att.getMimeType(), att.getSizeBytes(),
                att.getUploadedBy(), timestamp(att.getUploadedAt()));
    }

    public List<WorkOrderAttachment> listAttachments(UUID tenantId, UUID workOrderId) {
        return jdbc.query("""
                SELECT * FROM work_order_attachment
                 WHERE tenant_id=? AND work_order_id=? ORDER BY uploaded_at
                """, WorkOrderRepository::mapAttachment, tenantId, workOrderId);
    }

    public long countAttachments(UUID tenantId, UUID workOrderId) {
        Long value = jdbc.queryForObject(
                "SELECT count(*) FROM work_order_attachment WHERE tenant_id=? AND work_order_id=?",
                Long.class, tenantId, workOrderId);
        return value == null ? 0 : value;
    }

    public boolean attachmentsBelongToWorkOrder(UUID tenantId, UUID workOrderId, List<UUID> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) return true;
        Integer count = namedJdbc.queryForObject("SELECT count(*) FROM work_order_attachment WHERE tenant_id=:tenantId AND work_order_id=:workOrderId AND id IN (:ids)",
                new MapSqlParameterSource("tenantId", tenantId).addValue("workOrderId", workOrderId).addValue("ids", attachmentIds), Integer.class);
        return count != null && count == attachmentIds.stream().distinct().count();
    }

    // ── 工单号生成（简单计数器，与 bill_no_seq 同模式）──

    public long nextWorkOrderSequence() {
        return jdbc.queryForObject("SELECT nextval('work_order_no_seq')", Long.class);
    }

    // ── mappers ──

    private Query workOrderQuery(UUID tenantId, String status, String riskLevel, List<UUID> filterUnitIds, String keyword, List<UUID> keywordUnitIds) {
        StringBuilder sql = new StringBuilder("SELECT * FROM work_order WHERE tenant_id=:tenantId");
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId);
        if (status != null) { sql.append(" AND status=:status"); params.addValue("status", status); }
        if (riskLevel != null) { sql.append(" AND risk_level=:riskLevel"); params.addValue("riskLevel", riskLevel); }
        if (filterUnitIds != null) {
            if (filterUnitIds.isEmpty()) sql.append(" AND 1=0");
            else { sql.append(" AND unit_id IN (:filterUnitIds)"); params.addValue("filterUnitIds", filterUnitIds); }
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (no ILIKE :keyword");
            params.addValue("keyword", "%" + keyword.trim() + "%");
            if (keywordUnitIds != null && !keywordUnitIds.isEmpty()) {
                sql.append(" OR unit_id IN (:keywordUnitIds)");
                params.addValue("keywordUnitIds", keywordUnitIds);
            }
            sql.append(")");
        }
        return new Query(sql, params);
    }

    private static WorkOrder mapWorkOrder(ResultSet rs, int row) throws SQLException {
        WorkOrder wo = new WorkOrder();
        wo.setId(rs.getObject("id", UUID.class));
        wo.setTenantId(rs.getObject("tenant_id", UUID.class));
        wo.setCommunityId(rs.getObject("community_id", UUID.class));
        wo.setUnitId(rs.getObject("unit_id", UUID.class));
        wo.setNo(rs.getString("no"));
        wo.setCategory(rs.getString("category"));
        wo.setDescription(rs.getString("description"));
        wo.setContactPhone(rs.getString("contact_phone"));
        wo.setStatus(rs.getString("status"));
        wo.setRiskLevel(rs.getString("risk_level"));
        wo.setAssignedRepairerId(rs.getObject("assigned_repairer_id", UUID.class));
        wo.setRecommendedRepairerId(rs.getObject("recommended_repairer_id", UUID.class));
        wo.setRecommendationReason(rs.getString("recommendation_reason"));
        BigDecimal confidence = rs.getBigDecimal("classification_confidence");
        wo.setClassificationConfidence(confidence);
        wo.setL3Reason(rs.getString("l3_reason"));
        wo.setClassifiedAt(instant(rs, "classified_at"));
        wo.setExpectedCompletionAt(instant(rs, "expected_completion_at"));
        wo.setCancelRequested(rs.getBoolean("cancel_requested"));
        wo.setCancelRequestReason(rs.getString("cancel_request_reason"));
        wo.setRejectReason(rs.getString("reject_reason"));
        wo.setOwnerFeedback(rs.getString("owner_feedback"));
        wo.setOwnerFeedbackSatisfied((Boolean) rs.getObject("owner_feedback_satisfied"));
        wo.setReopenRequested(rs.getBoolean("reopen_requested"));
        wo.setReopenRequestedAt(instant(rs, "reopen_requested_at"));
        wo.setClosedWithoutOwnerConfirmation(rs.getBoolean("closed_without_owner_confirmation"));
        wo.setCompletedAt(instant(rs, "completed_at"));
        wo.setVersion(rs.getLong("version"));
        wo.setCreatedAt(instant(rs, "created_at"));
        wo.setUpdatedAt(instant(rs, "updated_at"));
        return wo;
    }

    private static WorkOrderEvent mapEvent(ResultSet rs, int row) throws SQLException {
        WorkOrderEvent e = new WorkOrderEvent();
        e.setId(rs.getObject("id", UUID.class));
        e.setTenantId(rs.getObject("tenant_id", UUID.class));
        e.setCommunityId(rs.getObject("community_id", UUID.class));
        e.setWorkOrderId(rs.getObject("work_order_id", UUID.class));
        e.setAction(rs.getString("action"));
        e.setFromState(rs.getString("from_state"));
        e.setToState(rs.getString("to_state"));
        e.setActorType(rs.getString("actor_type"));
        e.setActorId(rs.getObject("actor_id", UUID.class));
        e.setActorName(rs.getString("actor_name"));
        e.setComment(rs.getString("comment"));
        e.setApprovalRequestId(rs.getObject("approval_request_id", UUID.class));
        e.setOccurredAt(instant(rs, "occurred_at"));
        return e;
    }

    private static WorkOrderAttachment mapAttachment(ResultSet rs, int row) throws SQLException {
        WorkOrderAttachment a = new WorkOrderAttachment();
        a.setId(rs.getObject("id", UUID.class));
        a.setTenantId(rs.getObject("tenant_id", UUID.class));
        a.setCommunityId(rs.getObject("community_id", UUID.class));
        a.setWorkOrderId(rs.getObject("work_order_id", UUID.class));
        a.setObjectKey(rs.getString("object_key"));
        a.setFileName(rs.getString("file_name"));
        a.setMimeType(rs.getString("mime_type"));
        a.setSizeBytes(rs.getLong("size_bytes"));
        a.setUploadedBy(rs.getObject("uploaded_by", UUID.class));
        a.setUploadedAt(instant(rs, "uploaded_at"));
        return a;
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private record Query(StringBuilder sql, MapSqlParameterSource params) { }
}
