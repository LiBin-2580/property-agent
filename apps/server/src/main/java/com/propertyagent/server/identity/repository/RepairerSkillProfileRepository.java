package com.propertyagent.server.identity.repository;

import com.propertyagent.server.identity.api.RepairerSkillProfiles.Profile;
import com.propertyagent.server.identity.api.RepairerSkillProfiles.ScopedProfile;
import com.propertyagent.server.identity.api.RepairerSkillProfiles.Skill;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
public class RepairerSkillProfileRepository {
    private static final String ACTIVE_REPAIRER = """
            a.status = 'ACTIVE' AND EXISTS (
                SELECT 1 FROM role_assignment r
                WHERE r.tenant_id = a.tenant_id AND r.account_id = a.id
                  AND r.role = 'ROLE-004' AND r.effective_to IS NULL
            )
            """;
    private static final String SCOPED_PROFILE = """
            SELECT p.account_id, p.primary_skill, p.secondary_skills, p.on_duty, p.max_active_orders
            FROM repairer_skill_profile p
            JOIN internal_account a
              ON (a.tenant_id, a.community_id, a.id) = (p.tenant_id, p.community_id, p.account_id)
            WHERE p.tenant_id = ? AND p.community_id = ? AND
            """ + ACTIVE_REPAIRER;

    private final JdbcTemplate jdbc;

    public RepairerSkillProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void activateContext(TenantContext scope) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, scope.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, scope.communityId().toString());
    }

    public boolean lockActiveRepairer(TenantContext scope, UUID accountId) {
        return !jdbc.queryForList("""
                SELECT a.id FROM internal_account a
                WHERE a.tenant_id = ? AND a.community_id = ? AND a.id = ? AND
                """ + ACTIVE_REPAIRER + " FOR UPDATE OF a", UUID.class,
                scope.tenantId(), scope.communityId(), accountId).isEmpty();
    }

    public Optional<Profile> find(TenantContext scope, UUID accountId) {
        return jdbc.query(SCOPED_PROFILE + " AND p.account_id = ?", RepairerSkillProfileRepository::map,
                scope.tenantId(), scope.communityId(), accountId).stream().map(ScopedProfile::profile).findFirst();
    }

    public void lockScopedAccounts(TenantContext scope) {
        jdbc.queryForList("""
                SELECT id FROM internal_account
                WHERE tenant_id = ? AND community_id = ?
                ORDER BY id FOR UPDATE
                """, UUID.class, scope.tenantId(), scope.communityId());
    }

    public List<ScopedProfile> listActive(TenantContext scope, boolean lockProfiles) {
        String sql = SCOPED_PROFILE + " ORDER BY p.account_id" + (lockProfiles ? " FOR UPDATE OF p" : "");
        return jdbc.query(sql, RepairerSkillProfileRepository::map, scope.tenantId(), scope.communityId());
    }

    public boolean save(TenantContext scope, UUID accountId, Profile profile) {
        String secondarySkills = profile.secondarySkills().stream().map(Skill::name)
                .collect(Collectors.joining(",", "{", "}"));
        return jdbc.update("""
                INSERT INTO repairer_skill_profile
                    (tenant_id, community_id, account_id, primary_skill, secondary_skills, on_duty, max_active_orders)
                VALUES (?, ?, ?, ?, CAST(? AS text[]), ?, ?)
                ON CONFLICT (tenant_id, community_id, account_id) DO UPDATE SET
                    primary_skill = EXCLUDED.primary_skill,
                    secondary_skills = EXCLUDED.secondary_skills,
                    on_duty = EXCLUDED.on_duty,
                    max_active_orders = EXCLUDED.max_active_orders,
                    updated_at = statement_timestamp()
                WHERE (repairer_skill_profile.primary_skill, repairer_skill_profile.secondary_skills,
                       repairer_skill_profile.on_duty, repairer_skill_profile.max_active_orders)
                    IS DISTINCT FROM
                      (EXCLUDED.primary_skill, EXCLUDED.secondary_skills, EXCLUDED.on_duty, EXCLUDED.max_active_orders)
                """, scope.tenantId(), scope.communityId(), accountId, profile.primarySkill().name(),
                secondarySkills, profile.onDuty(), profile.maxActiveOrders()) == 1;
    }

    private static ScopedProfile map(ResultSet rs, int row) throws SQLException {
        var skillsArray = rs.getArray("secondary_skills");
        try {
            var secondarySkills = Arrays.stream((String[]) skillsArray.getArray()).map(Skill::valueOf).toList();
            var profile = new Profile(Skill.valueOf(rs.getString("primary_skill")), secondarySkills,
                    rs.getBoolean("on_duty"), rs.getInt("max_active_orders"));
            return new ScopedProfile(rs.getObject("account_id", UUID.class), profile);
        } finally {
            skillsArray.free();
        }
    }
}
