package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collection;
import java.util.UUID;

/**
 * knowledge 模块 JdbcTemplate 仓库的事务局部双域上下文与 CSV 谓词参数辅助。
 *
 * <p>JDBC 路径不经过 MyBatis 的 {@code TenantSqlInterceptor}，每个语句前都必须
 * 显式执行 {@code set_config(..., true)}；本类集中该逻辑，避免仓库间复制
 * （编码约定 §2.2）。调用方必须处于活动事务中。</p>
 */
final class KnowledgeJdbcScope {

    /** 空集合哨兵：避免 {@code string_to_array('')} 产生空数组歧义。 */
    static final String NO_ROLE = "-";

    private KnowledgeJdbcScope() {
    }

    static void activate(JdbcTemplate jdbc, UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                communityId.toString());
    }

    /** 角色/受众集合 → MyBatis {@code string_to_array} 逗号分隔参数；空集用哨兵。 */
    static String csvOrNone(Collection<String> values) {
        return values == null || values.isEmpty() ? NO_ROLE : String.join(",", values);
    }
}
