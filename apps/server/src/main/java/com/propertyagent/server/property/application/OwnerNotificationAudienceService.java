package com.propertyagent.server.property.application;

import com.propertyagent.server.operations.api.OwnerNotificationAudiencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 只查询当前社区已生效的房屋绑定，不读取账号状态。 */
@Service
public class OwnerNotificationAudienceService implements OwnerNotificationAudiencePort {
    private final JdbcTemplate jdbc;

    public OwnerNotificationAudienceService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<UUID> eligibleAccountIds(UUID tenantId, UUID communityId, List<UUID> buildingIds, LocalDate today) {
        String sql = "SELECT DISTINCT b.owner_account_id FROM property_owner_binding b "
                + "JOIN property_unit u ON u.id=b.unit_id AND u.tenant_id=b.tenant_id "
                + "AND u.community_id=b.community_id "
                + "WHERE b.tenant_id=? AND b.community_id=? AND b.effective_to IS NULL "
                + "AND b.effective_from<=? "
                + (buildingIds.isEmpty() ? "" : "AND u.building_id = ANY (?) ")
                + "ORDER BY b.owner_account_id";
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql);
            statement.setObject(1, tenantId);
            statement.setObject(2, communityId);
            statement.setObject(3, today);
            if (!buildingIds.isEmpty()) statement.setArray(4, connection.createArrayOf("uuid", buildingIds.toArray()));
            return statement;
        }, (rs, row) -> (UUID) rs.getObject(1));
    }

    @Override
    public List<UUID> eligibleExplicitAccountIds(UUID tenantId, UUID communityId, List<UUID> accountIds, LocalDate today) {
        if (accountIds.isEmpty()) return List.of();
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement("SELECT DISTINCT owner_account_id "
                    + "FROM property_owner_binding WHERE tenant_id=? AND community_id=? "
                    + "AND effective_to IS NULL AND effective_from<=? AND owner_account_id=ANY (?) "
                    + "ORDER BY owner_account_id");
            statement.setObject(1, tenantId);
            statement.setObject(2, communityId);
            statement.setObject(3, today);
            statement.setArray(4, connection.createArrayOf("uuid", accountIds.toArray()));
            return statement;
        }, (rs, row) -> (UUID) rs.getObject(1));
    }

    @Override
    public long countBuildings(UUID tenantId, UUID communityId, List<UUID> buildingIds) {
        if (buildingIds.isEmpty()) return 0;
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM building "
                    + "WHERE tenant_id=? AND community_id=? AND id=ANY (?)");
            statement.setObject(1, tenantId);
            statement.setObject(2, communityId);
            statement.setArray(3, connection.createArrayOf("uuid", buildingIds.toArray()));
            return statement;
        }, rs -> { rs.next(); return rs.getLong(1); });
    }
}
