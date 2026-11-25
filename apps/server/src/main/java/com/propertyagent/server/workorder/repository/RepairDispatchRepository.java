package com.propertyagent.server.workorder.repository;

import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Repository
public class RepairDispatchRepository {
    private final JdbcTemplate jdbc;

    public RepairDispatchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, Integer> activeOrders(TenantContext scope) {
        return jdbc.query("""
                SELECT assigned_repairer_id, count(*) AS active_orders
                FROM work_order
                WHERE tenant_id = ? AND community_id = ? AND assigned_repairer_id IS NOT NULL
                  AND status IN ('PENDING_ACCEPTANCE', 'IN_PROGRESS')
                GROUP BY assigned_repairer_id
                """, rows -> {
            Map<UUID, Integer> counts = new HashMap<>();
            while (rows.next()) {
                counts.put(rows.getObject("assigned_repairer_id", UUID.class), rows.getInt("active_orders"));
            }
            return counts;
        }, scope.tenantId(), scope.communityId());
    }
}
