package com.propertyagent.server.billing.repository;

import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * M6 复杂账务 SQL 仓库。所有 SQL 显式带 tenant_id，并在当前事务设置 RLS 上下文。
 */
@Repository
public class BillingRepository {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public BillingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public void activateContext(TenantContext ctx) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                ctx.communityId().toString());
    }

    public void insertChargeStandard(ChargeStandardRow row) {
        jdbc.update("""
                INSERT INTO charge_standard
                  (id, tenant_id, community_id, name, fee_type, unit_price, billing_period,
                   effective_from, effective_to, status, version, created_by, created_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.name(), row.feeType(),
                row.unitPrice(), row.billingPeriod(), row.effectiveFrom(), row.effectiveTo(), row.status(),
                row.version(), row.createdBy(), timestamp(row.createdAt()), row.updatedBy(), timestamp(row.updatedAt()));
    }

    public Optional<ChargeStandardRow> findChargeStandard(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM charge_standard WHERE tenant_id = ? AND id = ? LIMIT 1",
                BillingRepository::mapChargeStandard, tenantId, id).stream().findFirst();
    }

    public int updateChargeStandard(ChargeStandardRow row) {
        return jdbc.update("""
                UPDATE charge_standard
                   SET name=?, unit_price=?, billing_period=?, effective_to=?,
                       status=?, updated_by=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND version=?
                """, row.name(), row.unitPrice(), row.billingPeriod(), row.effectiveTo(), row.status(),
                row.updatedBy(), timestamp(row.updatedAt()), row.tenantId(), row.id(), row.version());
    }

    // ===== 31 收费标准批量导入批次（charge_standard_import_batch，V35）=====

    public void insertImportBatch(ImportBatchRow row) {
        jdbc.update("""
                INSERT INTO charge_standard_import_batch
                  (id, tenant_id, community_id, file_name, status, total_rows, valid_rows,
                   error_count, rows, errors, summary, created_by, created_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.fileName(), row.status(),
                row.totalRows(), row.validRows(), row.errorCount(), row.rowsJson(), row.errorsJson(),
                row.summaryJson(), row.createdBy(), timestamp(row.createdAt()), row.version());
    }

    public Optional<ImportBatchRow> findImportBatch(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM charge_standard_import_batch WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapImportBatch, tenantId, id).stream().findFirst();
    }

    public int confirmImportBatch(UUID tenantId, UUID id, long expectedVersion,
                                  String summaryJson, Instant confirmedAt) {
        return jdbc.update("""
                UPDATE charge_standard_import_batch
                   SET status='CONFIRMED', summary=?::jsonb, confirmed_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND version=? AND status='READY'
                """, summaryJson, timestamp(confirmedAt), tenantId, id, expectedVersion);
    }

    public void markImportBatchFailed(UUID tenantId, UUID id) {
        jdbc.update("""
                UPDATE charge_standard_import_batch
                   SET status='FAILED', version=version+1
                 WHERE tenant_id=? AND id=? AND status='READY'
                """, tenantId, id);
    }

    /** 既有 ACTIVE 收费标准的 name+fee_type 键集合（导入冲突复核用）。 */
    public Set<String> listActiveStandardKeys(UUID tenantId, UUID communityId) {
        return new HashSet<>(jdbc.query("""
                SELECT name, fee_type FROM charge_standard
                 WHERE tenant_id=? AND community_id=? AND status='ACTIVE'
                """, (rs, n) -> rs.getString("name").toLowerCase(java.util.Locale.ROOT) + "\u0001"
                        + rs.getString("fee_type").trim(),
                tenantId, communityId));
    }

    // ===== 16.d 收费标准调整申请与生效历史（charge_standard_adjustment / charge_standard_history，V37）=====

    public void insertAdjustment(StandardAdjustmentRow row) {
        jdbc.update("""
                INSERT INTO charge_standard_adjustment
                  (id, tenant_id, community_id, standard_id, standard_name, fee_type, billing_period,
                   old_unit_price, new_unit_price, effective_from, old_version, status, requested_by,
                   approval_id, created_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.standardId(), row.standardName(),
                row.feeType(), row.billingPeriod(), row.oldUnitPrice(), row.newUnitPrice(),
                row.effectiveFrom(), row.oldVersion(), row.status(), row.requestedBy(),
                row.approvalId(), timestamp(row.createdAt()), row.version());
    }

    public Optional<StandardAdjustmentRow> findAdjustment(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM charge_standard_adjustment WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapStandardAdjustment, tenantId, id).stream().findFirst();
    }

    public Optional<StandardAdjustmentRow> findPendingAdjustmentByStandard(UUID tenantId, UUID standardId) {
        return jdbc.query("""
                SELECT * FROM charge_standard_adjustment
                 WHERE tenant_id=? AND standard_id=? AND status='PENDING' LIMIT 1
                """, BillingRepository::mapStandardAdjustment, tenantId, standardId).stream().findFirst();
    }

    public List<StandardAdjustmentRow> listAdjustments(UUID tenantId, UUID communityId, String status,
                                               long offset, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM charge_standard_adjustment"
                + " WHERE tenant_id=? AND community_id=?");
        List<Object> params = new java.util.ArrayList<>(List.of(tenantId, communityId));
        if (status != null) {
            sql.append(" AND status=?");
            params.add(status);
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbc.query(sql.toString(), BillingRepository::mapStandardAdjustment, params.toArray());
    }

    public long countAdjustments(UUID tenantId, UUID communityId, String status) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM charge_standard_adjustment"
                + " WHERE tenant_id=? AND community_id=?");
        List<Object> params = new java.util.ArrayList<>(List.of(tenantId, communityId));
        if (status != null) {
            sql.append(" AND status=?");
            params.add(status);
        }
        Long count = jdbc.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0 : count;
    }

    public int markAdjustmentDecided(UUID tenantId, UUID id, String status, UUID approvalId,
                                     UUID decidedBy, Instant decidedAt) {
        return jdbc.update("""
                UPDATE charge_standard_adjustment
                   SET status=?, approval_id=?, decided_by=?, decided_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND status='PENDING'
                """, status, approvalId, decidedBy, timestamp(decidedAt), tenantId, id);
    }

    public int markAdjustmentRejected(UUID tenantId, UUID id, String status, Instant decidedAt) {
        return jdbc.update("""
                UPDATE charge_standard_adjustment
                   SET status=?, decided_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND status='PENDING'
                """, status, Timestamp.from(decidedAt), tenantId, id);
    }

    public void setAdjustmentApproval(UUID tenantId, UUID id, UUID approvalId) {
        jdbc.update("""
                UPDATE charge_standard_adjustment
                   SET approval_id=?, version=version+1
                 WHERE tenant_id=? AND id=? AND status='PENDING'
                """, approvalId, tenantId, id);
    }

    public void insertHistory(HistoryRow row) {
        jdbc.update("""
                INSERT INTO charge_standard_history
                  (id, tenant_id, community_id, adjustment_id, standard_name, fee_type, billing_period,
                   old_standard_id, old_unit_price, new_standard_id, new_unit_price, effective_from,
                   decided_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.adjustmentId(), row.standardName(),
                row.feeType(), row.billingPeriod(), row.oldStandardId(), row.oldUnitPrice(),
                row.newStandardId(), row.newUnitPrice(), row.effectiveFrom(), row.decidedBy(),
                timestamp(row.createdAt()));
    }

    public List<HistoryRow> listHistoryByStandard(UUID tenantId, UUID communityId, UUID standardId,
                                                  long offset, int limit) {
        return jdbc.query("""
                SELECT * FROM charge_standard_history
                 WHERE tenant_id=? AND community_id=?
                   AND (old_standard_id=? OR new_standard_id=?)
                 ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, BillingRepository::mapHistory, tenantId, communityId, standardId, standardId, limit, offset);
    }

    public long countHistoryByStandard(UUID tenantId, UUID communityId, UUID standardId) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM charge_standard_history
                 WHERE tenant_id=? AND community_id=? AND (old_standard_id=? OR new_standard_id=?)
                """, Long.class, tenantId, communityId, standardId, standardId);
        return count == null ? 0 : count;
    }

    public List<ChargeStandardRow> listChargeStandards(UUID tenantId, UUID communityId, String keyword,
                                                        String feeType, String status, long offset, int limit) {
        MapSqlParameterSource params = chargeStandardFilterParams(tenantId, communityId, keyword, feeType, status)
                .addValue("offset", offset).addValue("limit", limit);
        StringBuilder sql = new StringBuilder("SELECT * FROM charge_standard WHERE tenant_id=:tenantId"
                + " AND community_id=:communityId");
        appendChargeStandardFilters(sql, params, keyword, feeType, status);
        sql.append(" ORDER BY effective_from DESC, created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        return namedJdbc.query(sql.toString(), params, BillingRepository::mapChargeStandard);
    }

    public long countChargeStandards(UUID tenantId, UUID communityId, String keyword,
                                    String feeType, String status) {
        MapSqlParameterSource params = chargeStandardFilterParams(tenantId, communityId, keyword, feeType, status);
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM charge_standard WHERE tenant_id=:tenantId"
                + " AND community_id=:communityId");
        appendChargeStandardFilters(sql, params, keyword, feeType, status);
        Long count = namedJdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0 : count;
    }

    private static MapSqlParameterSource chargeStandardFilterParams(UUID tenantId, UUID communityId,
                                                                     String keyword, String feeType, String status) {
        return new MapSqlParameterSource("tenantId", tenantId).addValue("communityId", communityId);
    }

    private static void appendChargeStandardFilters(StringBuilder sql, MapSqlParameterSource params,
                                                     String keyword, String feeType, String status) {
        if (keyword != null) {
            sql.append(" AND name ILIKE :namePattern ESCAPE E'\\\\'");
            params.addValue("namePattern", "%" + escapeLike(keyword) + "%");
        }
        if (feeType != null) {
            sql.append(" AND fee_type=:feeType");
            params.addValue("feeType", feeType);
        }
        if (status != null) {
            sql.append(" AND status=:status");
            params.addValue("status", status);
        }
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public Optional<ChargeStandardRow> findApplicableStandard(UUID tenantId, String feeType,
                                                               LocalDate periodStart, LocalDate periodEnd) {
        return jdbc.query("""
                SELECT * FROM charge_standard
                 WHERE tenant_id=? AND fee_type=? AND status='ACTIVE'
                   AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                 ORDER BY effective_from DESC, created_at DESC LIMIT 1
                """, BillingRepository::mapChargeStandard,
                tenantId, feeType, periodStart, periodEnd).stream().findFirst();
    }

    public boolean activeBillExists(UUID tenantId, UUID unitId, String feeType,
                                    LocalDate periodStart, LocalDate periodEnd) {
        Integer value = jdbc.queryForObject("""
                SELECT count(*) FROM bill
                 WHERE tenant_id=? AND unit_id=? AND fee_type=? AND period_start=? AND period_end=?
                   AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID')
                """, Integer.class, tenantId, unitId, feeType, periodStart, periodEnd);
        return value != null && value > 0;
    }

    public long countActiveBillsForPeriod(UUID tenantId, UUID unitId, String feeType,
                                          LocalDate periodStart, LocalDate periodEnd) {
        Integer value = jdbc.queryForObject("""
                SELECT count(*) FROM bill
                 WHERE tenant_id=? AND unit_id=? AND fee_type=? AND period_start=? AND period_end=?
                   AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID')
                """, Integer.class, tenantId, unitId, feeType, periodStart, periodEnd);
        return value == null ? 0 : value;
    }

    public void insertPreview(PreviewRow row) {
        jdbc.update("""
                INSERT INTO bill_preview
                  (id, tenant_id, community_id, fee_type, period_start, period_end, unit_ids,
                   items, error_count, summary, expires_at, status, created_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?::jsonb, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.feeType(), row.periodStart(),
                row.periodEnd(), row.unitIdsJson(), row.itemsJson(), row.errorCount(), row.summaryJson(),
                timestamp(row.expiresAt()), row.status(), row.createdBy(), timestamp(row.createdAt()));
    }

    public Optional<PreviewRow> findPreview(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM bill_preview WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapPreview, tenantId, id).stream().findFirst();
    }

    public Optional<PreviewRow> findPreviewForUpdate(UUID tenantId, UUID id) {
        // 不使用 FOR UPDATE：uk_bill_active_period 唯一索引 + DataIntegrityViolationException
        // 已保证并发生成安全，避免与 REQUIRES_NEW expirePreview 产生死锁。
        return jdbc.query("SELECT * FROM bill_preview WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapPreview, tenantId, id).stream().findFirst();
    }

    public void consumePreview(UUID tenantId, UUID id) {
        jdbc.update("UPDATE bill_preview SET status='CONSUMED' WHERE tenant_id=? AND id=?", tenantId, id);
    }

    /**
     * 以独立事务将预览标记为 EXPIRED，确保即使调用方事务回滚，EXPIRED 状态也已提交。
     * REQUIRES_NEW 挂起外层事务并获取新连接；需在新连接上设置 RLS 上下文（FORCE RLS 策略要求）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expirePreview(UUID tenantId, UUID id, UUID communityId) {
        // REQUIRES_NEW 获取的新连接没有 app.tenant_id/community_id，需手动设置
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
        jdbc.update("UPDATE bill_preview SET status='EXPIRED' WHERE tenant_id=? AND id=?", tenantId, id);
    }

    public void insertDraftBill(Bill bill) {
        jdbc.update("""
                INSERT INTO bill
                  (id, tenant_id, community_id, unit_id, fee_type, amount, paid_amount, unpaid_amount,
                   period_start, period_end, due_date, status, arrears_days, basis, preview_id,
                   version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """, bill.getId(), bill.getTenantId(), bill.getCommunityId(), bill.getUnitId(),
                bill.getFeeType(), bill.getAmount(), bill.getPaidAmount(), bill.getUnpaidAmount(),
                bill.getPeriodStart(), bill.getPeriodEnd(), bill.getDueDate(), bill.getStatus(),
                bill.getArrearsDays(), bill.getBasis(), bill.getPreviewId(), timestamp(bill.getCreatedAt()), timestamp(bill.getUpdatedAt()));
    }

    public int[] insertDraftBills(List<Bill> bills) {
        return jdbc.batchUpdate("""
                INSERT INTO bill
                  (id, tenant_id, community_id, unit_id, fee_type, amount, paid_amount, unpaid_amount,
                   period_start, period_end, due_date, status, arrears_days, basis, preview_id,
                   version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """, bills.stream().map(bill -> new Object[]{bill.getId(), bill.getTenantId(),
                bill.getCommunityId(), bill.getUnitId(), bill.getFeeType(), bill.getAmount(),
                bill.getPaidAmount(), bill.getUnpaidAmount(), bill.getPeriodStart(), bill.getPeriodEnd(),
                bill.getDueDate(), bill.getStatus(), bill.getArrearsDays(), bill.getBasis(), bill.getPreviewId(),
                timestamp(bill.getCreatedAt()), timestamp(bill.getUpdatedAt())}).toList());
    }

    public List<Bill> findBillsByPreviewForUpdate(UUID tenantId, UUID previewId) {
        // DRAFT_PREVIEW 账单仅由同一预览的 generate 请求访问，不需要 FOR UPDATE。
        return jdbc.query("""
                SELECT * FROM bill WHERE tenant_id=? AND preview_id=? ORDER BY id
                """, BillingRepository::mapBill, tenantId, previewId);
    }

    public List<Long> nextBillSequences(int count) {
        if (count <= 0) {
            return List.of();
        }
        return jdbc.query("SELECT nextval('bill_no_seq') AS value FROM generate_series(1, ?)",
                (rs, rowNum) -> rs.getLong("value"), count);
    }

    public int confirmDraftBill(UUID tenantId, UUID billId, String no, Instant confirmedAt) {
        return jdbc.update("""
                UPDATE bill SET no=?, status='CONFIRMED_UNPAID', confirmed_at=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND status='DRAFT_PREVIEW'
                """, no, timestamp(confirmedAt), timestamp(confirmedAt), tenantId, billId);
    }

    public int[] confirmDraftBills(UUID tenantId, List<BillNumberAssignment> assignments, Instant confirmedAt) {
        Timestamp now = timestamp(confirmedAt);
        return jdbc.batchUpdate("""
                UPDATE bill SET no=?, status='CONFIRMED_UNPAID', confirmed_at=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND status='DRAFT_PREVIEW'
                """, assignments.stream().map(assignment -> new Object[]{assignment.no(), now, now,
                tenantId, assignment.billId()}).toList());
    }

    public Optional<Bill> findBill(UUID tenantId, UUID billId) {
        return jdbc.query("SELECT * FROM bill WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapBill, tenantId, billId).stream().findFirst();
    }

    public Optional<UUID> findBillIdByNumber(TenantContext ctx, String number) {
        return jdbc.query("""
                SELECT id FROM bill WHERE tenant_id=? AND community_id=? AND no=? AND status<>'DRAFT_PREVIEW'
                """, (rs, n) -> rs.getObject("id", UUID.class), ctx.tenantId(), ctx.communityId(), number)
                .stream().findFirst();
    }

    /** 聚合到账单所属房屋，缴费责任人在业务层依据当前有效绑定去重。 */
    public List<UnpaidUnitCount> unpaidByUnit(TenantContext ctx, String feeType, UUID unitId,
                                             LocalDate periodStart, LocalDate periodEnd,
                                             LocalDate today, boolean overdueOnly, Integer minDays) {
        StringBuilder sql = new StringBuilder("""
                SELECT b.unit_id, count(*) AS bill_count, sum(b.unpaid_amount) AS unpaid
                FROM bill b
                WHERE b.tenant_id=:tenantId AND b.community_id=:communityId
                  AND b.status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID') AND b.unpaid_amount>0
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", ctx.tenantId())
                .addValue("communityId", ctx.communityId());
        if (feeType != null) {
            sql.append(" AND b.fee_type=:feeType");
            params.addValue("feeType", feeType);
        }
        if (overdueOnly || minDays != null) {
            sql.append(" AND b.due_date<:today");
            params.addValue("today", today);
        }
        if (minDays != null) {
            sql.append(" AND (:today-b.due_date)>=:minDays");
            params.addValue("minDays", minDays);
        }
        appendArrearsFilters(sql, params, unitId == null ? null : List.of(unitId), periodStart, periodEnd);
        sql.append(" GROUP BY b.unit_id ORDER BY b.unit_id");
        return namedJdbc.query(sql.toString(), params,
                (rs, n) -> new UnpaidUnitCount(rs.getObject("unit_id", UUID.class),
                        rs.getLong("bill_count"), rs.getBigDecimal("unpaid")));
    }

    public record UnpaidUnitCount(UUID unitId, long billCount, BigDecimal unpaid) {}

    public List<Bill> findBills(UUID tenantId, Collection<UUID> billIds) {
        if (billIds.isEmpty()) {
            return List.of();
        }
        return namedJdbc.query("""
                SELECT * FROM bill WHERE tenant_id=:tenantId AND id IN (:ids) ORDER BY id
                """, new MapSqlParameterSource("tenantId", tenantId).addValue("ids", billIds),
                BillingRepository::mapBill);
    }

    public List<Bill> findBillsForUpdate(UUID tenantId, Collection<UUID> billIds) {
        if (billIds.isEmpty()) {
            return List.of();
        }
        return namedJdbc.query("""
                SELECT * FROM bill WHERE tenant_id=:tenantId AND id IN (:ids) ORDER BY id FOR UPDATE
                """, new MapSqlParameterSource("tenantId", tenantId).addValue("ids", billIds),
                BillingRepository::mapBill);
    }

    public int updateBillAmounts(UUID tenantId, UUID billId, BigDecimal paid, BigDecimal unpaid,
                                 String status, Instant updatedAt) {
        return jdbc.update("""
                UPDATE bill SET paid_amount=?, unpaid_amount=?, status=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=?
                """, paid, unpaid, status, timestamp(updatedAt), tenantId, billId);
    }

    public int[] updateBillAmounts(UUID tenantId, List<BillAmountUpdate> updates, Instant updatedAt) {
        Timestamp now = timestamp(updatedAt);
        return jdbc.batchUpdate("""
                UPDATE bill SET paid_amount=?, unpaid_amount=?, status=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND version=?
                """, updates.stream().map(update -> new Object[]{update.paidAmount(), update.unpaidAmount(),
                update.status(), now, tenantId, update.billId(), update.version()}).toList());
    }

    public int cancelBill(UUID tenantId, UUID billId, long version, String reason, Instant now) {
        return jdbc.update("""
                UPDATE bill SET status='CANCELLED', cancelled_at=?, cancelled_reason=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND id=? AND version=? AND status='CONFIRMED_UNPAID'
                """, timestamp(now), reason, timestamp(now), tenantId, billId, version);
    }

    public List<Bill> listBills(UUID tenantId, String feeType, String status, UUID unitId,
                                LocalDate periodStart, LocalDate periodEnd, long offset, int limit) {
        Query query = billQuery(tenantId, feeType, status, unitId, periodStart, periodEnd);
        query.sql().append(" ORDER BY b.created_at DESC LIMIT :limit OFFSET :offset");
        query.params().addValue("limit", limit).addValue("offset", offset);
        return namedJdbc.query(query.sql().toString(), query.params(), BillingRepository::mapBill);
    }

    public long countBills(UUID tenantId, String feeType, String status, UUID unitId,
                           LocalDate periodStart, LocalDate periodEnd) {
        Query query = billQuery(tenantId, feeType, status, unitId, periodStart, periodEnd);
        String countSql = query.sql().toString().replaceFirst("SELECT b\\.\\*", "SELECT count(*)");
        Long value = namedJdbc.queryForObject(countSql, query.params(), Long.class);
        return value == null ? 0 : value;
    }

    private Query billQuery(UUID tenantId, String feeType, String status, UUID unitId,
                            LocalDate periodStart, LocalDate periodEnd) {
        StringBuilder sql = new StringBuilder("SELECT b.* FROM bill b WHERE b.tenant_id=:tenantId AND b.status<>'DRAFT_PREVIEW'");
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId);
        if (feeType != null) { sql.append(" AND b.fee_type=:feeType"); params.addValue("feeType", feeType); }
        if (status != null) { sql.append(" AND b.status=:status"); params.addValue("status", status); }
        if (unitId != null) { sql.append(" AND b.unit_id=:unitId"); params.addValue("unitId", unitId); }
        if (periodStart != null) { sql.append(" AND b.period_end>=:periodStart"); params.addValue("periodStart", periodStart); }
        if (periodEnd != null) { sql.append(" AND b.period_start<=:periodEnd"); params.addValue("periodEnd", periodEnd); }
        return new Query(sql, params);
    }

    public void insertPayment(PaymentRow row) {
        jdbc.update("""
                INSERT INTO payment
                  (id, tenant_id, community_id, amount, paid_at, method, reference, note,
                   operator_id, created_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """, row.id(), row.tenantId(), row.communityId(), row.amount(), timestamp(row.paidAt()),
                row.method(), row.reference(), row.note(), row.operatorId(), timestamp(row.createdAt()));
    }

    public void insertAllocation(AllocationRow row) {
        jdbc.update("""
                INSERT INTO payment_allocation
                  (id, tenant_id, community_id, payment_id, bill_id, amount, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.paymentId(), row.billId(),
                row.amount(), timestamp(row.createdAt()));
    }

    public int[] insertAllocations(List<AllocationRow> rows) {
        return jdbc.batchUpdate("""
                INSERT INTO payment_allocation
                  (id, tenant_id, community_id, payment_id, bill_id, amount, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, rows.stream().map(row -> new Object[]{row.id(), row.tenantId(), row.communityId(),
                row.paymentId(), row.billId(), row.amount(), timestamp(row.createdAt())}).toList());
    }

    public Optional<PaymentRow> findPayment(UUID tenantId, UUID paymentId) {
        return jdbc.query("SELECT * FROM payment WHERE tenant_id=? AND id=? LIMIT 1",
                BillingRepository::mapPayment, tenantId, paymentId).stream().findFirst();
    }

    public List<AllocationRow> listAllocations(UUID tenantId, UUID paymentId) {
        return jdbc.query("SELECT * FROM payment_allocation WHERE tenant_id=? AND payment_id=? ORDER BY created_at",
                BillingRepository::mapAllocation, tenantId, paymentId);
    }

    public List<AllocationRow> listAllocationsByBill(UUID tenantId, UUID billId) {
        return jdbc.query("SELECT * FROM payment_allocation WHERE tenant_id=? AND bill_id=? ORDER BY created_at",
                BillingRepository::mapAllocation, tenantId, billId);
    }

    public List<PaymentRow> listPaymentsByBill(UUID tenantId, UUID billId) {
        return jdbc.query("""
                SELECT DISTINCT p.* FROM payment p
                JOIN payment_allocation pa ON pa.payment_id=p.id AND pa.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND pa.bill_id=? ORDER BY p.paid_at
                """, BillingRepository::mapPayment, tenantId, billId);
    }

    public void insertAdjustment(AdjustmentRow row) {
        jdbc.update("""
                INSERT INTO payment_adjustment
                  (id, tenant_id, community_id, payment_id, bill_id, type, amount, reason,
                   operator_id, created_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """, row.id(), row.tenantId(), row.communityId(), row.paymentId(), row.billId(),
                row.type(), row.amount(), row.reason(), row.operatorId(), timestamp(row.createdAt()));
    }

    public int[] insertAdjustments(List<AdjustmentRow> rows) {
        return jdbc.batchUpdate("""
                INSERT INTO payment_adjustment
                  (id, tenant_id, community_id, payment_id, bill_id, type, amount, reason,
                   operator_id, created_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """, rows.stream().map(row -> new Object[]{row.id(), row.tenantId(), row.communityId(),
                row.paymentId(), row.billId(), row.type(), row.amount(), row.reason(), row.operatorId(),
                timestamp(row.createdAt())}).toList());
    }

    public List<AdjustmentRow> listAdjustmentsByBill(UUID tenantId, UUID billId) {
        return jdbc.query("SELECT * FROM payment_adjustment WHERE tenant_id=? AND bill_id=? ORDER BY created_at",
                BillingRepository::mapAdjustment, tenantId, billId);
    }

    public BigDecimal adjustedAmount(UUID tenantId, UUID billId) {
        BigDecimal value = jdbc.queryForObject("""
                SELECT COALESCE(sum(amount),0) FROM payment_adjustment WHERE tenant_id=? AND bill_id=?
                """, BigDecimal.class, tenantId, billId);
        return value == null ? BigDecimal.ZERO : value;
    }

    public BigDecimal adjustedAmount(UUID tenantId, UUID paymentId, UUID billId) {
        BigDecimal value = jdbc.queryForObject("""
                SELECT COALESCE(sum(amount),0) FROM payment_adjustment
                 WHERE tenant_id=? AND payment_id=? AND bill_id=?
                """, BigDecimal.class, tenantId, paymentId, billId);
        return value == null ? BigDecimal.ZERO : value;
    }

    public Map<UUID, BigDecimal> adjustedAmounts(UUID tenantId, UUID paymentId, Collection<UUID> billIds) {
        if (billIds.isEmpty()) {
            return Map.of();
        }
        return namedJdbc.query("""
                SELECT bill_id, COALESCE(sum(amount),0) adjusted
                  FROM payment_adjustment
                 WHERE tenant_id=:tenantId AND payment_id=:paymentId AND bill_id IN (:billIds)
                 GROUP BY bill_id
                """, new MapSqlParameterSource("tenantId", tenantId)
                        .addValue("paymentId", paymentId).addValue("billIds", billIds),
                rs -> {
                    java.util.HashMap<UUID, BigDecimal> result = new java.util.HashMap<>();
                    while (rs.next()) {
                        result.put(rs.getObject("bill_id", UUID.class), rs.getBigDecimal("adjusted"));
                    }
                    return result;
                });
    }

    public boolean billHasPaymentHistory(UUID tenantId, UUID billId) {
        Integer value = jdbc.queryForObject("""
                SELECT count(*) FROM payment_allocation WHERE tenant_id=? AND bill_id=?
                """, Integer.class, tenantId, billId);
        return value != null && value > 0;
    }

    public List<Bill> listArrears(UUID tenantId, String feeType, Collection<UUID> unitIds,
                                  LocalDate periodStart, LocalDate periodEnd, int minDays, Integer maxDays,
                                  LocalDate today, long offset, int limit) {
        Query query = arrearsQuery("SELECT b.*", tenantId, feeType, unitIds,
                periodStart, periodEnd, minDays, maxDays, today);
        query.sql().append(" ORDER BY b.due_date, b.id LIMIT :limit OFFSET :offset");
        query.params().addValue("limit", limit).addValue("offset", offset);
        return namedJdbc.query(query.sql().toString(), query.params(), BillingRepository::mapBill);
    }

    public ArrearsStageCountsRow arrearsStageCounts(UUID tenantId, String feeType, Collection<UUID> unitIds,
                                                    LocalDate periodStart, LocalDate periodEnd,
                                                    int minDays, Integer maxDays, LocalDate today) {
        Query query = arrearsQuery("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE (:today-b.due_date) BETWEEN 1 AND 6) AS days1to6,
                       count(*) FILTER (WHERE (:today-b.due_date) BETWEEN 7 AND 14) AS days7to14,
                       count(*) FILTER (WHERE (:today-b.due_date) BETWEEN 15 AND 29) AS days15to29,
                       count(*) FILTER (WHERE (:today-b.due_date)>=30) AS days30plus
                """, tenantId, feeType, unitIds, periodStart, periodEnd, minDays, maxDays, today);
        return namedJdbc.queryForObject(query.sql().toString(), query.params(),
                (rs, n) -> new ArrearsStageCountsRow(rs.getLong("total"), rs.getLong("days1to6"),
                        rs.getLong("days7to14"), rs.getLong("days15to29"), rs.getLong("days30plus")));
    }

    public record ArrearsStageCountsRow(long total, long days1To6, long days7To14,
                                         long days15To29, long days30Plus) {
    }

    private Query arrearsQuery(String select, UUID tenantId, String feeType, Collection<UUID> unitIds,
                               LocalDate periodStart, LocalDate periodEnd, int minDays, Integer maxDays,
                               LocalDate today) {
        StringBuilder sql = new StringBuilder(select).append("""
                 FROM bill b WHERE b.tenant_id=:tenantId
                  AND b.status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID')
                  AND b.unpaid_amount>0 AND b.due_date<:today
                  AND (:today-b.due_date)>=:minDays
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("today", today).addValue("minDays", minDays);
        if (maxDays != null) {
            sql.append(" AND (:today-b.due_date)<=:maxDays");
            params.addValue("maxDays", maxDays);
        }
        if (feeType != null) { sql.append(" AND b.fee_type=:feeType"); params.addValue("feeType", feeType); }
        appendArrearsFilters(sql, params, unitIds, periodStart, periodEnd);
        return new Query(sql, params);
    }

    private void appendArrearsFilters(StringBuilder sql, MapSqlParameterSource params,
                                      Collection<UUID> unitIds, LocalDate periodStart, LocalDate periodEnd) {
        if (unitIds != null) {
            if (unitIds.isEmpty()) {
                sql.append(" AND 1=0");
            } else {
                sql.append(" AND b.unit_id IN (:unitIds)");
                params.addValue("unitIds", unitIds);
            }
        }
        if (periodStart != null) {
            sql.append(" AND b.period_end>=:periodStart");
            params.addValue("periodStart", periodStart);
        }
        if (periodEnd != null) {
            sql.append(" AND b.period_start<=:periodEnd");
            params.addValue("periodEnd", periodEnd);
        }
    }

    public List<Bill> listOwnerBills(UUID tenantId, Collection<UUID> unitIds, String status,
                                     long offset, int limit) {
        if (unitIds.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("""
                SELECT * FROM bill WHERE tenant_id=:tenantId AND unit_id IN (:unitIds)
                  AND status<>'DRAFT_PREVIEW'
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("unitIds", unitIds).addValue("offset", offset).addValue("limit", limit);
        if (status != null) { sql.append(" AND status=:status"); params.addValue("status", status); }
        sql.append(" ORDER BY created_at DESC LIMIT :limit OFFSET :offset");
        return namedJdbc.query(sql.toString(), params, BillingRepository::mapBill);
    }

    public long countOwnerBills(UUID tenantId, Collection<UUID> unitIds, String status) {
        if (unitIds.isEmpty()) {
            return 0;
        }
        StringBuilder sql = new StringBuilder("""
                SELECT count(*) FROM bill WHERE tenant_id=:tenantId AND unit_id IN (:unitIds)
                  AND status<>'DRAFT_PREVIEW'
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("unitIds", unitIds);
        if (status != null) { sql.append(" AND status=:status"); params.addValue("status", status); }
        Long value = namedJdbc.queryForObject(sql.toString(), params, Long.class);
        return value == null ? 0 : value;
    }

    /**
     * 已到期的指定状态账单计数（业主首页摘要专用，due_date < CURRENT_DATE）。
     */
    public long countOverdueByStatus(UUID tenantId, Collection<UUID> unitIds, String status) {
        if (unitIds.isEmpty()) return 0;
        Long value = namedJdbc.queryForObject("""
                SELECT count(*) FROM bill
                WHERE tenant_id=:tenantId AND unit_id IN (:unitIds)
                  AND status=:status AND due_date < CURRENT_DATE
                """,
                new MapSqlParameterSource("tenantId", tenantId)
                        .addValue("unitIds", unitIds)
                        .addValue("status", status),
                Long.class);
        return value == null ? 0 : value;
    }

    public StatsRow stats(UUID tenantId, LocalDate start, LocalDate end, LocalDate today) {
        return jdbc.queryForObject("""
                SELECT
                  COALESCE(sum(amount) FILTER (WHERE status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID') AND due_date<=?),0) confirmed,
                  COALESCE(sum(paid_amount) FILTER (WHERE status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID') AND due_date<=?),0) collected,
                  COALESCE(sum(amount) FILTER (WHERE status='CANCELLED'),0) cancelled,
                  COALESCE(sum(amount) FILTER (WHERE status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID') AND due_date>?),0) not_due
                FROM bill WHERE tenant_id=? AND period_end>=? AND period_start<=?
                """, (rs, n) -> new StatsRow(rs.getBigDecimal("confirmed"), rs.getBigDecimal("collected"),
                        rs.getBigDecimal("cancelled"), rs.getBigDecimal("not_due")),
                today, today, today, tenantId, start, end);
    }

    public BigDecimal cashReceived(UUID tenantId, LocalDate start, LocalDate end) {
        BigDecimal value = jdbc.queryForObject("""
                SELECT COALESCE(sum(amount),0) FROM payment
                 WHERE tenant_id=? AND paid_at>=? AND paid_at<?
                """, BigDecimal.class, tenantId, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        return value == null ? BigDecimal.ZERO : value;
    }

    /** 收款趋势的截止时间与账款记录的数据库时间一致。 */
    public Instant receiptSnapshotTime() {
        return jdbc.queryForObject("SELECT transaction_timestamp()",
                (rs, row) -> rs.getTimestamp(1).toInstant());
    }

    /** 按收款月份、方式聚合；先合计每笔调整，避免多账单分配放大原始收款。 */
    public List<ReceiptTrendRow> receiptTrend(TenantContext ctx, Instant start, Instant end, Instant asOf) {
        return jdbc.query("""
                SELECT to_char(p.paid_at AT TIME ZONE 'Asia/Shanghai','YYYY-MM') AS month_key,
                       p.method, sum(p.amount) registered, sum(COALESCE(a.amount,0)) adjusted
                  FROM payment p
                  LEFT JOIN (
                    SELECT payment_id, sum(amount) amount FROM payment_adjustment
                     WHERE tenant_id=? AND community_id=? AND created_at<=?
                     GROUP BY payment_id
                  ) a ON a.payment_id=p.id
                 WHERE p.tenant_id=? AND p.community_id=? AND p.created_at<=?
                   AND p.paid_at>=? AND p.paid_at<?
                 GROUP BY 1, p.method ORDER BY 1, p.method
                """, (rs, n) -> new ReceiptTrendRow(rs.getString("month_key"), rs.getString("method"),
                        rs.getBigDecimal("registered"), rs.getBigDecimal("adjusted")),
                ctx.tenantId(), ctx.communityId(), timestamp(asOf),
                ctx.tenantId(), ctx.communityId(), timestamp(asOf), timestamp(start), timestamp(end));
    }

    public record ReceiptTrendRow(String month, String method, BigDecimal registered, BigDecimal adjusted) {
    }

    public boolean tryClaimIdempotency(UUID tenantId, String key, String requestHash, Instant now) {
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
                """, tenantId, key, requestHash, timestamp(now), timestamp(now.plusSeconds(86400))) == 1;
    }

    public Optional<IdempotencyRow> findIdempotency(UUID tenantId, String key) {
        return jdbc.query("""
                SELECT request_hash,response::text,status FROM idempotency_record
                 WHERE tenant_id=? AND key=? LIMIT 1
                """, (rs, n) -> new IdempotencyRow(rs.getString(1), rs.getString(2), rs.getString(3)),
                tenantId, key).stream().findFirst();
    }

    public void completeIdempotency(UUID tenantId, String key, String response) {
        jdbc.update("""
                UPDATE idempotency_record SET response=?::jsonb,status='COMPLETED'
                 WHERE tenant_id=? AND key=? AND status='RUNNING'
                """, response, tenantId, key);
    }

    private static ChargeStandardRow mapChargeStandard(ResultSet rs, int row) throws SQLException {
        return new ChargeStandardRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getString("name"), rs.getString("fee_type"),
                rs.getBigDecimal("unit_price"), rs.getString("billing_period"),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
                rs.getString("status"), rs.getLong("version"), rs.getObject("created_by", UUID.class),
                instant(rs, "created_at"), rs.getObject("updated_by", UUID.class),
                instant(rs, "updated_at"));
    }

    private static PreviewRow mapPreview(ResultSet rs, int row) throws SQLException {
        return new PreviewRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getString("fee_type"),
                rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                rs.getString("unit_ids"), rs.getString("items"), rs.getInt("error_count"),
                rs.getString("summary"), instant(rs, "expires_at"), rs.getString("status"),
                rs.getObject("created_by", UUID.class), instant(rs, "created_at"));
    }

    private static ImportBatchRow mapImportBatch(ResultSet rs, int row) throws SQLException {
        return new ImportBatchRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getString("file_name"), rs.getString("status"),
                rs.getInt("total_rows"), rs.getInt("valid_rows"), rs.getInt("error_count"),
                rs.getString("rows"), rs.getString("errors"), rs.getString("summary"),
                rs.getObject("created_by", UUID.class), instant(rs, "created_at"),
                instant(rs, "confirmed_at"), rs.getLong("version"));
    }

    private static StandardAdjustmentRow mapStandardAdjustment(ResultSet rs, int row) throws SQLException {
        return new StandardAdjustmentRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getObject("standard_id", UUID.class),
                rs.getString("standard_name"), rs.getString("fee_type"), rs.getString("billing_period"),
                rs.getBigDecimal("old_unit_price"), rs.getBigDecimal("new_unit_price"),
                rs.getObject("effective_from", LocalDate.class), rs.getLong("old_version"),
                rs.getString("status"), rs.getObject("requested_by", UUID.class),
                rs.getObject("approval_id", UUID.class), rs.getObject("decided_by", UUID.class),
                instant(rs, "decided_at"), rs.getLong("version"), instant(rs, "created_at"));
    }

    private static HistoryRow mapHistory(ResultSet rs, int row) throws SQLException {
        return new HistoryRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getObject("adjustment_id", UUID.class),
                rs.getString("standard_name"), rs.getString("fee_type"), rs.getString("billing_period"),
                rs.getObject("old_standard_id", UUID.class), rs.getBigDecimal("old_unit_price"),
                rs.getObject("new_standard_id", UUID.class), rs.getBigDecimal("new_unit_price"),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("decided_by", UUID.class),
                instant(rs, "created_at"));
    }

    private static Bill mapBill(ResultSet rs, int row) throws SQLException {
        Bill bill = new Bill();
        bill.setId(rs.getObject("id", UUID.class)); bill.setTenantId(rs.getObject("tenant_id", UUID.class));
        bill.setCommunityId(rs.getObject("community_id", UUID.class)); bill.setUnitId(rs.getObject("unit_id", UUID.class));
        bill.setNo(rs.getString("no")); bill.setFeeType(rs.getString("fee_type")); bill.setAmount(rs.getBigDecimal("amount"));
        bill.setPaidAmount(rs.getBigDecimal("paid_amount")); bill.setUnpaidAmount(rs.getBigDecimal("unpaid_amount"));
        bill.setPeriodStart(rs.getObject("period_start", LocalDate.class)); bill.setPeriodEnd(rs.getObject("period_end", LocalDate.class));
        bill.setDueDate(rs.getObject("due_date", LocalDate.class)); bill.setStatus(rs.getString("status"));
        bill.setArrearsDays((Integer) rs.getObject("arrears_days")); bill.setBasis(rs.getString("basis"));
        bill.setConfirmedAt(instant(rs, "confirmed_at")); bill.setCancelledAt(instant(rs, "cancelled_at"));
        bill.setCancelledReason(rs.getString("cancelled_reason")); bill.setPreviewId(rs.getObject("preview_id", UUID.class));
        bill.setVersion(rs.getLong("version")); bill.setCreatedAt(instant(rs, "created_at"));
        bill.setUpdatedAt(instant(rs, "updated_at")); return bill;
    }

    private static PaymentRow mapPayment(ResultSet rs, int row) throws SQLException {
        return new PaymentRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getBigDecimal("amount"),
                instant(rs, "paid_at"), rs.getString("method"), rs.getString("reference"),
                rs.getString("note"), rs.getObject("operator_id", UUID.class),
                instant(rs, "created_at"), rs.getLong("version"));
    }

    private static AllocationRow mapAllocation(ResultSet rs, int row) throws SQLException {
        return new AllocationRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getObject("payment_id", UUID.class),
                rs.getObject("bill_id", UUID.class), rs.getBigDecimal("amount"),
                instant(rs, "created_at"));
    }

    private static AdjustmentRow mapAdjustment(ResultSet rs, int row) throws SQLException {
        return new AdjustmentRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getObject("payment_id", UUID.class),
                rs.getObject("bill_id", UUID.class), rs.getString("type"), rs.getBigDecimal("amount"),
                rs.getString("reason"), rs.getObject("operator_id", UUID.class),
                instant(rs, "created_at"), rs.getLong("version"));
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public record ChargeStandardRow(UUID id, UUID tenantId, UUID communityId, String name,
                                    String feeType, BigDecimal unitPrice, String billingPeriod,
                                    LocalDate effectiveFrom, LocalDate effectiveTo, String status,
                                    long version, UUID createdBy, Instant createdAt,
                                    UUID updatedBy, Instant updatedAt) { }
    public record ImportBatchRow(UUID id, UUID tenantId, UUID communityId, String fileName, String status,
                                 int totalRows, int validRows, int errorCount, String rowsJson,
                                 String errorsJson, String summaryJson, UUID createdBy, Instant createdAt,
                                 Instant confirmedAt, long version) { }
    public record StandardAdjustmentRow(UUID id, UUID tenantId, UUID communityId, UUID standardId,
                                String standardName, String feeType, String billingPeriod,
                                BigDecimal oldUnitPrice, BigDecimal newUnitPrice, LocalDate effectiveFrom,
                                long oldVersion, String status, UUID requestedBy, UUID approvalId,
                                UUID decidedBy, Instant decidedAt, long version, Instant createdAt) { }
    public record HistoryRow(UUID id, UUID tenantId, UUID communityId, UUID adjustmentId,
                             String standardName, String feeType, String billingPeriod,
                             UUID oldStandardId, BigDecimal oldUnitPrice, UUID newStandardId,
                             BigDecimal newUnitPrice, LocalDate effectiveFrom, UUID decidedBy,
                             Instant createdAt) { }
    public record PreviewRow(UUID id, UUID tenantId, UUID communityId, String feeType,
                             LocalDate periodStart, LocalDate periodEnd, String unitIdsJson,
                             String itemsJson, int errorCount, String summaryJson, Instant expiresAt,
                             String status, UUID createdBy, Instant createdAt) { }
    public record PaymentRow(UUID id, UUID tenantId, UUID communityId, BigDecimal amount,
                             Instant paidAt, String method, String reference, String note,
                             UUID operatorId, Instant createdAt, long version) { }
    public record AllocationRow(UUID id, UUID tenantId, UUID communityId, UUID paymentId,
                                UUID billId, BigDecimal amount, Instant createdAt) { }
    public record AdjustmentRow(UUID id, UUID tenantId, UUID communityId, UUID paymentId,
                                UUID billId, String type, BigDecimal amount, String reason,
                                UUID operatorId, Instant createdAt, long version) { }
    public record StatsRow(BigDecimal confirmed, BigDecimal collected,
                           BigDecimal cancelled, BigDecimal notDue) { }
    public record IdempotencyRow(String requestHash, String response, String status) { }
    public record BillNumberAssignment(UUID billId, String no) { }
    public record BillAmountUpdate(UUID billId, BigDecimal paidAmount, BigDecimal unpaidAmount, String status, long version) { }
    private record Query(StringBuilder sql, MapSqlParameterSource params) { }
}
