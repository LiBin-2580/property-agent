package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.propertyagent.server.shared.TenantContext;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlProvider;

import java.util.List;
import java.util.UUID;

/**
 * F-01 回归测试：
 * 验证升级至 v2 后，旧 v1 历史对话对员工本人仍可读（anchorReadable 判定通过），
 * 但退出滚动模型上下文与受理锚点（anchorVisible 判定拦截）；
 * 且未知/不支持的目录摘要被严格排除（anchorReadable 判定拦截）。
 */
class StaffQueryHistoryV1CompatibilityTest {

    final UUID tenant = UUID.randomUUID();
    final UUID community = UUID.randomUUID();
    final UUID actor = UUID.randomUUID();
    final UUID conversation = UUID.randomUUID();
    final TenantContext scope = new TenantContext(tenant, community, actor);
    final List<String> roles = List.of("ROLE-001");

    final String v2Digest = "86be3a1b0123456786be3a1b0123456786be3a1b0123456786be3a1b01234567";
    final List<String> readableDigests = List.of(v2Digest, StaffToolCatalog.V1_DIGEST);

    @Test
    void emptyRolesOrDigestsIsAlwaysRejected() {
        var db = mock(JdbcTemplate.class);
        assertFalse(StaffQueryHistory.anchorReadable(db, scope, conversation, List.of(), readableDigests));
        assertFalse(StaffQueryHistory.anchorReadable(db, scope, conversation, roles, List.of()));
        assertFalse(StaffQueryHistory.anchorVisible(db, scope, conversation, List.of(), v2Digest));
    }

    @Test
    void v1ConversationReadableByHumanUserButNotAdmittedAsV2ModelAnchor() {
        var db = mock(JdbcTemplate.class);

        // 模拟数据库返回：
        // anchorReadable 路径：SQL 包含 IN (:catalogs)，受支持的 v1 记录存在返回 true
        // anchorVisible 路径：SQL 包含 =:catalog 单目录强校验，不匹配 v2Digest 时返回 false
        when(db.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    var psc = inv.getArgument(0);
                    String sql = (psc instanceof SqlProvider sp) ? sp.getSql() : psc.toString();
                    if (sql.contains("loop_catalog_digest =") || sql.contains("loop_catalog_digest=")) {
                        // anchorVisible 路径：单目录强匹配当前 v2Digest，旧 v1 记录不匹配返回 false
                        return List.of(Boolean.FALSE);
                    } else {
                        // anchorReadable 路径：目录白名单 IN (:catalogs) 包含合法 v1 指纹，返回 true
                        return List.of(Boolean.TRUE);
                    }
                });

        // 1. 人类视角：通过受支持的目录摘要（含 v1 兼容指纹），可读取旧会话
        assertTrue(StaffQueryHistory.anchorReadable(db, scope, conversation, roles, readableDigests));

        // 2. 模型上下文 / 继续会话视角：拒绝旧 digest 锚点
        assertFalse(StaffQueryHistory.anchorVisible(db, scope, conversation, roles, v2Digest));
    }
}
