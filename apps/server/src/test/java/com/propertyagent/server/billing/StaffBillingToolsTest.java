package com.propertyagent.server.billing;

import com.propertyagent.server.billing.application.BillSummaryApplicationService;
import com.propertyagent.server.billing.application.BillingApplicationService;
import com.propertyagent.server.billing.application.StaffBillingTools;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.billing.repository.BillingRepository.UnpaidUnitCount;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.property.api.BillingPropertyQueryService.UnitBillingBrief;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StaffBillingToolsTest {
    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void countsPrimaryPayersAcrossUnitsAndShowsUnassignedBillsSeparately() {
        TenantContext tenant = new TenantContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        TenantContext.set(tenant);
        UUID firstUnit = UUID.randomUUID();
        UUID secondUnit = UUID.randomUUID();
        UUID vacantUnit = UUID.randomUUID();
        UUID payer = UUID.randomUUID();
        BillingRepository repository = mock(BillingRepository.class);
        BillingPropertyQueryService property = mock(BillingPropertyQueryService.class);
        when(repository.unpaidByUnit(eq(tenant), eq("PROPERTY_FEE"), isNull(), isNull(), isNull(), any(), eq(true), eq(15)))
                .thenReturn(List.of(new UnpaidUnitCount(firstUnit, 2, new BigDecimal("120.00")),
                        new UnpaidUnitCount(secondUnit, 1, new BigDecimal("30.00")),
                        new UnpaidUnitCount(vacantUnit, 1, new BigDecimal("70.00"))));
        when(property.listUnits(tenant.tenantId(), List.of(firstUnit, secondUnit, vacantUnit)))
                .thenReturn(List.of(new UnitBillingBrief(firstUnit, "A-101", BigDecimal.TEN, payer, "演示业主"),
                        new UnitBillingBrief(secondUnit, "B-202", BigDecimal.TEN, payer, "演示业主"),
                        new UnitBillingBrief(vacantUnit, "C-303", BigDecimal.TEN, null, null)));
        var source = new StaffBillingTools(mock(BillingApplicationService.class), mock(BillSummaryApplicationService.class),
                repository, property);

        var section = source.execute("billing_unpaid_people", Map.of("feeType", "PROPERTY_FEE", "minArrearsDays", 15), 1)
                .get(0);

        assertThat(section.total()).isEqualTo(1);
        assertThat(section.summary()).contains("只统计已逾期账单", "去重 1 人", "共 4 张账单", "1 张尚未分配责任人");
        assertThat(section.rows()).singleElement().satisfies(row ->
                assertThat(row.values()).containsEntry("units", 2L).containsEntry("bills", 3L).containsEntry("unpaid", "150.00"));
    }
}
