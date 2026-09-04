package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * DashboardQueryService RLS 初始化失败降级测试。
 *
 * <p>验证 ensureRlsContext 失败时，六项指标全部为 null，
 * unavailableMetrics 包含六项 RLS_CONTEXT_ERROR。</p>
 */
class DashboardRlsFailureTest {

    @Test
    void rlsContextInitializationFailure_allMetricsUnavailable() {
        // 模拟 JdbcTemplate 在所有调用时抛出异常（含 varargs queryForObject）
        JdbcTemplate failingJdbc = mock(JdbcTemplate.class,
                invocation -> { throw new RuntimeException("connection closed"); });

        // 创建空贡献者列表的 DashboardQueryService
        DashboardQueryService service = new DashboardQueryService(
                List.<DashboardMetricContributor>of(), failingJdbc);

        // 设置 TenantContext 和认证
        UUID tenantId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID communityId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        var auth = new UsernamePasswordAuthenticationToken("test", null, List.of());
        auth.setDetails(new TenantContext(tenantId, communityId, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        try {
            DashboardSummaryResponse result = service.getSummary();

            // 六项指标全部为 null
            assertNull(result.pendingWorkItems(), "pendingWorkItems should be null on RLS failure");
            assertNull(result.overdueWorkOrders(), "overdueWorkOrders should be null on RLS failure");
            assertNull(result.pendingApprovals(), "pendingApprovals should be null on RLS failure");
            assertNull(result.activeDisputes(), "activeDisputes should be null on RLS failure");
            assertNull(result.pausedAgents(), "pausedAgents should be null on RLS failure");
            assertNull(result.arrearsSummary(), "arrearsSummary should be null on RLS failure");

            // unavailableMetrics 包含六项 RLS_CONTEXT_ERROR
            assertNotNull(result.unavailableMetrics());
            assertEquals(6, result.unavailableMetrics().size(),
                    "unavailableMetrics should contain all 6 metrics");

            for (DashboardSummaryResponse.UnavailableMetric metric : result.unavailableMetrics()) {
                assertEquals("RLS_CONTEXT_ERROR", metric.code(),
                        "metric " + metric.metric() + " should have RLS_CONTEXT_ERROR code");
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
